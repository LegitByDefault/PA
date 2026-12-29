#!/usr/bin/env python3
"""Evaluate compositional image/text matching on the MIT COLA multiobjects split."""
from __future__ import annotations

import argparse
import json
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

import numpy as np
import onnxruntime as ort
from datasets import load_dataset
from huggingface_hub import hf_hub_download
from PIL import Image
from transformers import AutoTokenizer, CLIPImageProcessor


def fetch_image(relative_path: str) -> tuple[str, Path]:
    if relative_path.startswith("/") or ".." in Path(relative_path).parts:
        raise ValueError(f"Unsafe dataset image path: {relative_path}")
    local_path = hf_hub_download(
        repo_id="array/cola",
        repo_type="dataset",
        filename=relative_path,
    )
    return relative_path, Path(local_path)


def normalize(vectors: np.ndarray) -> np.ndarray:
    values = np.asarray(vectors, dtype=np.float32)
    norms = np.linalg.norm(values, axis=1, keepdims=True)
    if not np.isfinite(values).all() or np.any(norms <= 0):
        raise RuntimeError("Encoder returned invalid or zero embeddings")
    return values / norms


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--image-model", type=Path, required=True)
    parser.add_argument("--text-model", type=Path, required=True)
    parser.add_argument("--processor", type=Path, required=True)
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--label", required=True)
    args = parser.parse_args()

    dataset = load_dataset("array/cola", "multiobjects", split="val")
    rows = [dict(dataset[index]) for index in range(len(dataset))]
    image_paths = sorted({
        str(row[field])
        for row in rows
        for field in ("image1", "image2")
    })

    downloaded: dict[str, Path] = {}
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = [pool.submit(fetch_image, path) for path in image_paths]
        for future in as_completed(futures):
            relative_path, local_path = future.result()
            downloaded[relative_path] = local_path

    image_processor = CLIPImageProcessor.from_pretrained(args.processor)
    tokenizer = AutoTokenizer.from_pretrained(args.tokenizer)
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    image_session = ort.InferenceSession(
        str(args.image_model), sess_options=options, providers=["CPUExecutionProvider"]
    )
    text_session = ort.InferenceSession(
        str(args.text_model), sess_options=options, providers=["CPUExecutionProvider"]
    )

    image_objects: list[Image.Image] = []
    for path in image_paths:
        with Image.open(downloaded[path]) as source:
            image_objects.append(source.convert("RGB"))

    image_vectors: list[np.ndarray] = []
    for start in range(0, len(image_objects), 8):
        pixels = image_processor(
            images=image_objects[start : start + 8], return_tensors="np"
        )["pixel_values"]
        image_vectors.append(
            image_session.run(["image_embedding"], {"pixel_values": pixels})[0]
        )
    images = normalize(np.concatenate(image_vectors, axis=0))
    image_index = {path: index for index, path in enumerate(image_paths)}

    captions: list[str] = []
    for row in rows:
        captions.extend([str(row["caption1"]), str(row["caption2"])])

    def encode_caption_set(prompts: list[str]) -> np.ndarray:
        vectors: list[np.ndarray] = []
        for start in range(0, len(prompts), 32):
            tokens = tokenizer(
                prompts[start : start + 32],
                padding="max_length",
                truncation=True,
                max_length=77,
                return_tensors="np",
            )
            vectors.append(
                text_session.run(
                    ["text_embedding"],
                    {
                        "input_ids": tokens["input_ids"].astype(np.int64, copy=False),
                        "attention_mask": tokens["attention_mask"].astype(np.int64, copy=False),
                    },
                )[0]
            )
        return normalize(np.concatenate(vectors, axis=0))

    def score_template(text_vectors: np.ndarray) -> dict[str, float]:
        pair_correct: list[bool] = []
        image_correct: list[bool] = []
        margins: list[float] = []
        for pair_index, row in enumerate(rows):
            first_image = image_index[str(row["image1"])]
            second_image = image_index[str(row["image2"])]
            first_caption = pair_index * 2
            second_caption = first_caption + 1
            first_first = float(images[first_image] @ text_vectors[first_caption])
            first_second = float(images[first_image] @ text_vectors[second_caption])
            second_first = float(images[second_image] @ text_vectors[first_caption])
            second_second = float(images[second_image] @ text_vectors[second_caption])
            first_ok = first_first > first_second
            second_ok = second_second > second_first
            image_correct.extend([first_ok, second_ok])
            pair_correct.append(first_ok and second_ok)
            margins.extend([first_first - first_second, second_second - second_first])
        return {
            "pair_accuracy_both_matches_correct": float(np.mean(pair_correct)),
            "per_image_matching_accuracy": float(np.mean(image_correct)),
            "mean_correct_vs_swapped_similarity_margin": float(np.mean(margins)),
            "median_correct_vs_swapped_similarity_margin": float(np.median(margins)),
            "negative_margin_rate": float(np.mean(np.asarray(margins) <= 0)),
        }

    prompt_sets = {
        "raw_caption": captions,
        "a_photo_of": [f"a photo of {caption}" for caption in captions],
        "a_photo_showing": [f"a photo showing {caption}" for caption in captions],
        "an_image_of": [f"an image of {caption}" for caption in captions],
    }
    template_metrics = {
        name: score_template(encode_caption_set(prompts))
        for name, prompts in prompt_sets.items()
    }
    result: dict[str, Any] = {
        "model": args.label,
        "dataset": "array/cola multiobjects validation",
        "dataset_license": "MIT annotations; Visual Genome images CC BY 4.0",
        "pairs": len(rows),
        "unique_images": len(image_paths),
        "prompt_template_metrics": template_metrics,
        "note": "Each pair contains two images and two captions with object/attribute or relation differences. A pair counts correct only when both image-caption assignments rank above the swapped caption. Prompt templates are compared without changing image embeddings.",
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
