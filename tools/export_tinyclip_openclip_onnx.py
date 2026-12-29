#!/usr/bin/env python3
"""Export the pruned TinyCLIP 22M/32 + 10M text checkpoint to split ONNX towers."""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import urllib.request
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn as nn
from PIL import Image
from transformers import CLIPImageProcessor, CLIPTokenizer
from tokenizers import AddedToken


MODEL_ARCH = "TinyCLIP-auto-ViT-22M-32-Text-10M"
CHECKPOINT_URL = (
    "https://github.com/wkcn/TinyCLIP-model-zoo/releases/download/checkpoints/"
    "TinyCLIP-auto-ViT-22M-32-Text-10M-LAION400M.pt"
)
EXPECTED_CHECKPOINT_SHA256 = "fadfe0486c7eb64208d2cfe4dec08120b284a37a11dc2c63cb5dfbac0ed4f018"
IMAGE_MEAN = (0.48145466, 0.4578275, 0.40821073)
IMAGE_STD = (0.26862954, 0.26130258, 0.27577711)
CONTEXT_LENGTH = 77


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


class ImageTower(nn.Module):
    def __init__(self, clip_model: nn.Module):
        super().__init__()
        self.clip_model = clip_model

    def forward(self, pixel_values: torch.Tensor) -> torch.Tensor:
        return self.clip_model.encode_image(pixel_values, normalized=True)


class TextTower(nn.Module):
    def __init__(self, clip_model: nn.Module):
        super().__init__()
        self.clip_model = clip_model

    def forward(self, input_ids: torch.Tensor) -> torch.Tensor:
        return self.clip_model.encode_text(input_ids, normalized=True)


def build_hf_tokenizer(open_clip_tokenizer, output_dir: Path) -> CLIPTokenizer:
    from open_clip.tokenizer import _tokenizer

    vocab = dict(_tokenizer.encoder)
    vocab["<|startoftext|>"] = vocab.pop("<start_of_text>")
    vocab["<|endoftext|>"] = vocab.pop("<end_of_text>")
    vocab_path = output_dir / "vocab.json"
    merges_path = output_dir / "merges.txt"
    output_dir.mkdir(parents=True, exist_ok=True)
    vocab_path.write_text(json.dumps(vocab, ensure_ascii=False), encoding="utf-8")
    merges = sorted(_tokenizer.bpe_ranks.items(), key=lambda pair: pair[1])
    merges_path.write_text(
        "#version: 0.2\n" + "\n".join(f"{pair[0]} {pair[1]}" for pair, _ in merges) + "\n",
        encoding="utf-8",
    )
    tokenizer = CLIPTokenizer(
        vocab_file=str(vocab_path),
        merges_file=str(merges_path),
        pad_token=AddedToken("!", special=False, normalized=False),
    )
    tokenizer.save_pretrained(output_dir)
    prompts = [
        "a photo of a red motorcycle in grass",
        "two people standing beside a truck",
        "a dog running through snow",
        "blue car at night",
        "person wearing a yellow jacket near a lake",
        "the cat's face, close-up!",
    ]
    reference = open_clip_tokenizer(prompts, context_length=CONTEXT_LENGTH).cpu().numpy()
    actual = tokenizer(
        prompts,
        padding="max_length",
        truncation=True,
        max_length=CONTEXT_LENGTH,
        return_tensors="np",
    )["input_ids"]
    if not np.array_equal(reference, actual):
        mismatch = np.argwhere(reference != actual)[0].tolist()
        row = mismatch[0]
        reference_ids = reference[row].tolist()
        actual_ids = actual[row].tolist()
        decoder = _tokenizer.decoder
        reference_tokens = [decoder.get(token_id, f"<id:{token_id}>") for token_id in reference_ids]
        actual_tokens = tokenizer.convert_ids_to_tokens(actual_ids)
        raise RuntimeError(
            "Hugging Face tokenizer does not match TinyCLIP BPE output. "
            f"Prompt={prompts[row]!r}; mismatch={mismatch}; "
            f"reference_ids={reference_ids}; actual_ids={actual_ids}; "
            f"reference_tokens={reference_tokens}; actual_tokens={actual_tokens}; "
            f"pad_token_id={tokenizer.pad_token_id}"
        )
    if tokenizer.pad_token_id != 0 or tokenizer.bos_token_id != 49406 or tokenizer.eos_token_id != 49407:
        raise RuntimeError("TinyCLIP CLIP tokenizer special-token IDs do not match the model.")
    return tokenizer


def build_image_processor(output_dir: Path, reference_preprocess, image_size: int):
    processor = CLIPImageProcessor(
        do_resize=True,
        size={"shortest_edge": image_size},
        resample=Image.Resampling.BICUBIC,
        do_center_crop=True,
        crop_size={"height": image_size, "width": image_size},
        do_rescale=True,
        rescale_factor=1.0 / 255.0,
        do_normalize=True,
        image_mean=list(IMAGE_MEAN),
        image_std=list(IMAGE_STD),
    )
    sample = Image.fromarray(
        np.random.default_rng(77).integers(0, 256, (317, 491, 3), dtype=np.uint8)
    )
    expected = reference_preprocess(sample).unsqueeze(0).cpu().numpy()
    actual = processor(images=sample, return_tensors="np")["pixel_values"]
    max_error = float(np.max(np.abs(expected - actual)))
    if max_error > 0.003:
        raise RuntimeError(f"Image preprocessing parity failed; max absolute error={max_error:.6f}")
    processor.save_pretrained(output_dir)
    return processor, max_error


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tinyclip-source", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--checkpoint", type=Path, default=None)
    parser.add_argument("--opset", type=int, default=17)
    args = parser.parse_args()

    sys.path.insert(0, str(args.tinyclip_source / "src"))
    import open_clip

    args.output.mkdir(parents=True, exist_ok=True)
    checkpoint = args.checkpoint or (args.output / "tinyclip-22m-checkpoint.pt")
    if not checkpoint.exists():
        urllib.request.urlretrieve(CHECKPOINT_URL, checkpoint)
    checkpoint_hash = sha256(checkpoint)
    if checkpoint_hash != EXPECTED_CHECKPOINT_SHA256:
        raise RuntimeError(
            f"Checkpoint SHA-256 mismatch: expected {EXPECTED_CHECKPOINT_SHA256}, got {checkpoint_hash}"
        )

    model, _, preprocess = open_clip.create_model_and_transforms(
        MODEL_ARCH,
        pretrained=str(checkpoint),
        device=torch.device("cpu"),
    )
    model.eval().cpu()
    tokenizer_fn = open_clip.get_tokenizer(MODEL_ARCH)
    tokenizer = build_hf_tokenizer(tokenizer_fn, args.output / "tokenizer")
    image_size = int(model.visual.image_size[0])
    _, preprocess_error = build_image_processor(
        args.output / "processor", preprocess, image_size
    )

    image_wrapper = ImageTower(model).eval()
    text_wrapper = TextTower(model).eval()
    generator = torch.Generator().manual_seed(12345)
    dummy_images = torch.randn((2, 3, image_size, image_size), generator=generator)
    prompts = ["a red motorcycle in grass", "a dog running through snow"]
    dummy_tokens = torch.from_numpy(
        tokenizer(
            prompts,
            padding="max_length",
            truncation=True,
            max_length=CONTEXT_LENGTH,
            return_tensors="np",
        )["input_ids"]
    ).long()

    image_path = args.output / "tinyclip_image.onnx"
    text_path = args.output / "tinyclip_text.onnx"
    with torch.no_grad():
        torch.onnx.export(
            image_wrapper,
            (dummy_images,),
            str(image_path),
            input_names=["pixel_values"],
            output_names=["image_embedding"],
            dynamic_axes={"pixel_values": {0: "batch"}, "image_embedding": {0: "batch"}},
            opset_version=args.opset,
            do_constant_folding=True,
            dynamo=False,
        )
        torch.onnx.export(
            text_wrapper,
            (dummy_tokens,),
            str(text_path),
            input_names=["input_ids"],
            output_names=["text_embedding"],
            dynamic_axes={"input_ids": {0: "batch"}, "text_embedding": {0: "batch"}},
            opset_version=args.opset,
            do_constant_folding=True,
            dynamo=False,
        )

    onnx.checker.check_model(onnx.load(str(image_path)))
    onnx.checker.check_model(onnx.load(str(text_path)))
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    image_session = ort.InferenceSession(str(image_path), sess_options=options, providers=["CPUExecutionProvider"])
    text_session = ort.InferenceSession(str(text_path), sess_options=options, providers=["CPUExecutionProvider"])
    with torch.no_grad():
        expected_image = image_wrapper(dummy_images).cpu().numpy()
        expected_text = text_wrapper(dummy_tokens).cpu().numpy()
    actual_image = image_session.run(["image_embedding"], {"pixel_values": dummy_images.numpy()})[0]
    actual_text = text_session.run(["text_embedding"], {"input_ids": dummy_tokens.numpy()})[0]
    image_cosine = np.sum(expected_image * actual_image, axis=1)
    text_cosine = np.sum(expected_text * actual_text, axis=1)
    if not np.isfinite(actual_image).all() or not np.isfinite(actual_text).all():
        raise RuntimeError("ONNX Runtime returned non-finite embeddings.")
    if float(np.min(image_cosine)) < 0.999 or float(np.min(text_cosine)) < 0.999:
        raise RuntimeError(
            f"PyTorch/ONNX parity failed: image={image_cosine.tolist()} text={text_cosine.tolist()}"
        )

    manifest = {
        "model_architecture": MODEL_ARCH,
        "pretraining": "LAION-400M",
        "license": "MIT",
        "tinyclip_source_commit": "ad981bf308f007c4a47c1b34786cc90bbfd2c43c",
        "checkpoint_url": CHECKPOINT_URL,
        "checkpoint_sha256": checkpoint_hash,
        "image_size": image_size,
        "context_length": CONTEXT_LENGTH,
        "embedding_dimension": int(actual_image.shape[1]),
        "image_preprocessing_max_abs_error": preprocess_error,
        "image_tower_minimum_cosine": float(np.min(image_cosine)),
        "text_tower_minimum_cosine": float(np.min(text_cosine)),
        "image_tower_bytes": image_path.stat().st_size,
        "text_tower_bytes": text_path.stat().st_size,
        "image_tower_sha256": sha256(image_path),
        "text_tower_sha256": sha256(text_path),
        "tokenizer_pad_id": tokenizer.pad_token_id,
    }
    (args.output / "export_manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
