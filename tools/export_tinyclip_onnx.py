#!/usr/bin/env python3
"""Export the MIT-licensed TinyCLIP checkpoint into separate ONNX embedding towers.

This script downloads the original checkpoint at export/build time. The Android
application must bundle the resulting ONNX files and tokenizer assets; it must
never download them at runtime.

Tested target API: transformers 4.49.x, PyTorch 2.5.x, ONNX 1.17.x.
"""
from __future__ import annotations

import argparse
from pathlib import Path

import torch
import onnx
from transformers import AutoTokenizer, CLIPModel, CLIPProcessor


MODEL_ID = "wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M"
# Pin the model snapshot so upstream changes cannot silently alter exports.
MODEL_REVISION = "c283bc6e4a503c2c0723d2921ec0251b74433861"


class ImageEncoder(torch.nn.Module):
    def __init__(self, model: CLIPModel) -> None:
        super().__init__()
        self.vision_model = model.vision_model
        self.visual_projection = model.visual_projection

    def forward(self, pixel_values: torch.Tensor) -> torch.Tensor:
        output = self.vision_model(pixel_values=pixel_values, return_dict=True)
        return self.visual_projection(output.pooler_output)


class TextEncoder(torch.nn.Module):
    def __init__(self, model: CLIPModel) -> None:
        super().__init__()
        self.text_model = model.text_model
        self.text_projection = model.text_projection

    def forward(
        self, input_ids: torch.Tensor, attention_mask: torch.Tensor
    ) -> torch.Tensor:
        output = self.text_model(
            input_ids=input_ids,
            attention_mask=attention_mask,
            return_dict=True,
        )
        return self.text_projection(output.pooler_output)


def export(
    output_dir: Path,
    model_id: str,
    opset: int,
    revision: str,
) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    torch.manual_seed(0)

    model = CLIPModel.from_pretrained(model_id, revision=revision).cpu().eval()
    tokenizer = AutoTokenizer.from_pretrained(model_id, revision=revision)
    processor = CLIPProcessor.from_pretrained(model_id, revision=revision)

    tokenizer_dir = output_dir / "tokenizer"
    tokenizer.save_pretrained(tokenizer_dir)
    processor.save_pretrained(output_dir / "processor")

    image_size = model.config.vision_config.image_size
    sample_pixels = torch.zeros(1, 3, image_size, image_size, dtype=torch.float32)
    sample_tokens = tokenizer(
        ["a red motorcycle parked in grass"],
        padding="max_length",
        truncation=True,
        max_length=model.config.text_config.max_position_embeddings,
        return_tensors="pt",
    )

    image_encoder = ImageEncoder(model).eval()
    text_encoder = TextEncoder(model).eval()

    torch.onnx.export(
        image_encoder,
        (sample_pixels,),
        output_dir / "tinyclip_image.onnx",
        input_names=["pixel_values"],
        output_names=["image_embedding"],
        dynamic_axes={
            "pixel_values": {0: "batch"},
            "image_embedding": {0: "batch"},
        },
        opset_version=opset,
        do_constant_folding=True,
        dynamo=False,
    )
    torch.onnx.export(
        text_encoder,
        (sample_tokens["input_ids"], sample_tokens["attention_mask"]),
        output_dir / "tinyclip_text.onnx",
        input_names=["input_ids", "attention_mask"],
        output_names=["text_embedding"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "sequence"},
            "attention_mask": {0: "batch", 1: "sequence"},
            "text_embedding": {0: "batch"},
        },
        opset_version=opset,
        do_constant_folding=True,
        dynamo=False,
    )

    # Validate graph structure and compare each exported tower with the original
    # Transformers implementation before these files can be considered usable.
    image_graph = onnx.load(output_dir / "tinyclip_image.onnx")
    text_graph = onnx.load(output_dir / "tinyclip_text.onnx")
    onnx.checker.check_model(image_graph)
    onnx.checker.check_model(text_graph)

    with torch.inference_mode():
        image_vector = image_encoder(sample_pixels)
        text_vector = text_encoder(
            sample_tokens["input_ids"], sample_tokens["attention_mask"]
        )
        reference_image = model.get_image_features(pixel_values=sample_pixels)
        reference_text = model.get_text_features(
            input_ids=sample_tokens["input_ids"],
            attention_mask=sample_tokens["attention_mask"],
        )
    if image_vector.shape[-1] != text_vector.shape[-1]:
        raise RuntimeError(
            f"Embedding mismatch: image={image_vector.shape}, text={text_vector.shape}"
        )
    if image_vector.shape[-1] != model.config.projection_dim:
        raise RuntimeError("Unexpected projection dimension")
    for label, actual, expected in (
        ("image", image_vector, reference_image),
        ("text", text_vector, reference_text),
    ):
        if not torch.isfinite(actual).all():
            raise RuntimeError(f"{label} encoder produced non-finite values")
        max_error = (actual - expected).abs().max().item()
        if max_error > 1e-4:
            raise RuntimeError(
                f"{label} encoder differs from Transformers reference: max error={max_error}"
            )

    (output_dir / "EXPORT_INFO.txt").write_text(
        "\n".join(
            [
                f"model_id={model_id}",
                f"model_revision={revision}",
                f"opset={opset}",
                "onnx_checker=passed",
                "pytorch_reference_parity=passed (max_abs_error <= 1e-4)",
                f"image_size={image_size}",
                f"projection_dim={model.config.projection_dim}",
                "source_checkpoint_license=MIT (retain upstream LICENSE notice)",
                "exported_as=separate image and text embedding towers",
                "",
            ]
        ),
        encoding="utf-8",
    )


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--model", default=MODEL_ID)
    parser.add_argument("--opset", type=int, default=17)
    parser.add_argument("--revision", default=MODEL_REVISION)
    args = parser.parse_args()
    export(args.output, args.model, args.opset, args.revision)


if __name__ == "__main__":
    main()
