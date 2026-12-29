#!/usr/bin/env python3
"""Small reproducible COCO image/text retrieval screen for TinyCLIP ONNX exports."""
from __future__ import annotations

import argparse
import json
import re
from concurrent.futures import ThreadPoolExecutor, as_completed
from io import BytesIO
from pathlib import Path
from typing import Any

import numpy as np
import onnxruntime as ort
import requests
from datasets import load_dataset
from PIL import Image
from transformers import AutoTokenizer, CLIPImageProcessor
from clip_tokenization import tokenize_fixed_length


LICENSE_IDS_FOR_BENCHMARK = {4, 5, 6, 7, 8}


def download_image(
    row: dict[str, Any], cache_dir: Path
) -> tuple[dict[str, Any], Image.Image]:
    cache_path = cache_dir / f"{int(row['image_id'])}.jpg"
    if cache_path.exists():
        try:
            with Image.open(cache_path) as cached:
                return row, cached.convert("RGB")
        except Exception:  # noqa: BLE001 - discard a corrupt cached image and fetch again
            cache_path.unlink(missing_ok=True)

    url = str(row["coco_url"])
    urls = [url.replace("http://", "https://", 1), url]
    last_error: Exception | None = None
    for candidate in dict.fromkeys(urls):
        try:
            response = requests.get(candidate, timeout=30)
            response.raise_for_status()
            cache_path.write_bytes(response.content)
            with Image.open(BytesIO(response.content)) as downloaded:
                return row, downloaded.convert("RGB")
        except Exception as error:  # noqa: BLE001 - retry the alternate COCO URL scheme
            last_error = error
    raise RuntimeError(f"Could not download COCO image {row.get('file_name')}: {last_error}")


def normalize(vectors: np.ndarray) -> np.ndarray:
    values = np.asarray(vectors, dtype=np.float32)
    norms = np.linalg.norm(values, axis=1, keepdims=True)
    if not np.isfinite(values).all() or np.any(norms <= 0):
        raise RuntimeError("Encoder returned invalid or zero embeddings")
    return values / norms


def recall_and_median(ranks: list[int], ks: tuple[int, ...]) -> dict[str, float]:
    return {
        **{f"recall_at_{k}": float(np.mean(np.asarray(ranks) <= k)) for k in ks},
        "median_rank": float(np.median(ranks)),
        "mean_rank": float(np.mean(ranks)),
    }


STOP_WORDS = {
    "a", "an", "the", "there", "is", "are", "was", "were", "be", "being",
    "this", "that", "these", "those", "some", "and", "with", "of", "it",
    "its", "they", "them", "he", "she", "his", "her", "their", "has", "have",
    "had", "do", "does", "did", "who", "which", "while",
}


def make_keyword_query(caption: str) -> str:
    words = re.findall(r"[a-z0-9]+", caption.lower())
    keywords = [word for word in words if word not in STOP_WORDS]
    return " ".join(keywords[:8])


def encode_texts(session: ort.InferenceSession, tokenizer: Any, texts: list[str]) -> np.ndarray:
    vectors: list[np.ndarray] = []
    for start in range(0, len(texts), 32):
        input_ids, attention_mask = tokenize_fixed_length(tokenizer, texts[start : start + 32], 77)
        feed = {"input_ids": input_ids}
        if any(item.name == "attention_mask" for item in session.get_inputs()):
            feed["attention_mask"] = attention_mask
        output = session.run(["text_embedding"], feed)[0]
        vectors.append(output)
    return normalize(np.concatenate(vectors, axis=0))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--image-model", type=Path, required=True)
    parser.add_argument("--text-model", type=Path, required=True)
    parser.add_argument("--processor", type=Path, required=True)
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--label", required=True)
    parser.add_argument("--images", type=int, default=500)
    parser.add_argument("--seed", type=int, default=20261229)
    parser.add_argument("--cache-dir", type=Path, default=Path("artifacts/coco-image-cache"))
    args = parser.parse_args()

    dataset = load_dataset("phiyodr/coco2017", split="validation")
    licensed = dataset.filter(lambda row: int(row["license"]) in LICENSE_IDS_FOR_BENCHMARK)
    if len(licensed) < args.images:
        raise RuntimeError(f"Only {len(licensed)} eligible images; requested {args.images}")
    selected = licensed.shuffle(seed=args.seed).select(range(args.images))
    rows = [dict(selected[index]) for index in range(len(selected))]
    args.cache_dir.mkdir(parents=True, exist_ok=True)

    downloaded: list[tuple[dict[str, Any], Image.Image]] = []
    failures: list[str] = []
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = [pool.submit(download_image, row, args.cache_dir) for row in rows]
        for future in as_completed(futures):
            try:
                downloaded.append(future.result())
            except Exception as error:  # noqa: BLE001 - report failed public test assets
                failures.append(str(error))
    if len(downloaded) < max(20, int(args.images * 0.8)):
        raise RuntimeError(
            f"Only {len(downloaded)}/{args.images} images downloaded; failures: {failures[:5]}"
        )
    downloaded.sort(key=lambda pair: int(pair[0]["image_id"]))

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

    image_vectors: list[np.ndarray] = []
    batch_size = 8
    for start in range(0, len(downloaded), batch_size):
        batch = [pair[1] for pair in downloaded[start : start + batch_size]]
        pixels = image_processor(images=batch, return_tensors="np")["pixel_values"]
        output = image_session.run(["image_embedding"], {"pixel_values": pixels})[0]
        image_vectors.append(output)
    images = normalize(np.concatenate(image_vectors, axis=0))

    captions: list[str] = []
    caption_owner: list[int] = []
    for image_index, (row, _) in enumerate(downloaded):
        for caption in row["captions"]:
            text = str(caption).strip()
            if text:
                captions.append(text)
                caption_owner.append(image_index)

    texts = encode_texts(text_session, tokenizer, captions)
    keyword_queries: list[str] = []
    keyword_owners: list[int] = []
    for caption, owner in zip(captions, caption_owner):
        query = make_keyword_query(caption)
        if query:
            keyword_queries.append(query)
            keyword_owners.append(owner)
    keyword_photo_queries = [f"a photo of {query}" for query in keyword_queries]
    keyword_texts = encode_texts(text_session, tokenizer, keyword_queries)
    keyword_photo_texts = encode_texts(text_session, tokenizer, keyword_photo_queries)

    similarity = images @ texts.T
    image_to_text_ranks: list[int] = []
    captions_by_image = [
        {i for i, owner in enumerate(caption_owner) if owner == image_index}
        for image_index in range(len(images))
    ]
    for image_index in range(len(images)):
        order = np.argsort(-similarity[image_index])
        relevant = captions_by_image[image_index]
        rank = min(int(np.where(order == i)[0][0]) + 1 for i in relevant)
        image_to_text_ranks.append(rank)

    text_to_image_similarity = texts @ images.T
    text_to_image_ranks: list[int] = []
    for caption_index, owner in enumerate(caption_owner):
        order = np.argsort(-text_to_image_similarity[caption_index])
        text_to_image_ranks.append(int(np.where(order == owner)[0][0]) + 1)

    keyword_similarity = keyword_texts @ images.T
    keyword_ranks: list[int] = []
    for query_index, owner in enumerate(keyword_owners):
        order = np.argsort(-keyword_similarity[query_index])
        keyword_ranks.append(int(np.where(order == owner)[0][0]) + 1)

    keyword_photo_similarity = keyword_photo_texts @ images.T
    keyword_photo_ranks: list[int] = []
    for query_index, owner in enumerate(keyword_owners):
        order = np.argsort(-keyword_photo_similarity[query_index])
        keyword_photo_ranks.append(int(np.where(order == owner)[0][0]) + 1)

    result = {
        "model": args.label,
        "dataset": "phiyodr/coco2017 validation",
        "dataset_license_filter_ids": sorted(LICENSE_IDS_FOR_BENCHMARK),
        "seed": args.seed,
        "requested_images": args.images,
        "evaluated_images": len(downloaded),
        "caption_queries": len(captions),
        "image_to_text": recall_and_median(image_to_text_ranks, (1, 5, 10)),
        "text_to_image": recall_and_median(text_to_image_ranks, (1, 5, 10)),
        "keyword_text_to_image_raw": recall_and_median(keyword_ranks, (1, 5, 10)),
        "keyword_text_to_image_photo_prompt": recall_and_median(keyword_photo_ranks, (1, 5, 10)),
        "image_download_failures": failures,
        "note": "Caption-to-image positives use the paired COCO image; image-to-caption positives include all captions paired with that image. This is a screening benchmark, not a full graded personal-library relevance study.",
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
