#!/usr/bin/env python3
"""Screen block-wise INT4 MatMul weight quantization for TinyCLIP ONNX towers."""
from __future__ import annotations

import argparse
import json
import shutil
import tempfile
from concurrent.futures import ThreadPoolExecutor, as_completed
from io import BytesIO
from pathlib import Path
from typing import Any

import numpy as np
import onnx
import onnxruntime as ort
import requests
from datasets import load_dataset
from onnxruntime.quantization import matmul_4bits_quantizer, quant_utils
from PIL import Image
from transformers import AutoTokenizer, CLIPImageProcessor

from clip_tokenization import tokenize_fixed_length


LICENSE_IDS_FOR_BENCHMARK = {4, 5, 6, 7, 8}
PROMPTS = [
    "a red motorcycle parked in green grass",
    "a blue truck beside a red car",
    "two dogs running through snow",
    "a person wearing a yellow jacket near a lake",
    "a close up of a brown horse eating hay",
    "a city street at night with bright signs",
    "a boat floating on a calm lake",
    "a small white dog sitting on a couch",
    "a black cat looking out of a window",
    "a group of people standing beside a truck",
    "a red motorcycle in front of a wooden barn",
    "a yellow school bus driving on a road",
    "a mountain covered in snow under a blue sky",
    "a person riding a bicycle on a dirt trail",
    "a green tractor parked next to a red barn",
    "a close-up photograph of a flower",
    "a dog jumping over a log in a forest",
    "a silver car parked on wet pavement",
    "a person holding a fishing rod beside a river",
    "a brown bear walking through a grassy field",
    "a white boat tied to a wooden dock",
    "a red truck carrying lumber",
    "a horse standing behind a wire fence",
    "a person in a dark coat walking through snow",
    "a black motorcycle parked beside a blue truck",
    "a small airplane flying above a lake",
    "a deer standing in tall grass",
    "a family sitting around a picnic table",
    "a close-up of a dog wearing a red collar",
    "a yellow kayak on a rocky beach",
    "a blue pickup truck parked under trees",
    "a person standing next to a large red tractor",
]


def normalize(vectors: np.ndarray) -> np.ndarray:
    values = np.asarray(vectors, dtype=np.float32)
    norms = np.linalg.norm(values, axis=1, keepdims=True)
    if not np.isfinite(values).all() or np.any(norms <= 0):
        raise RuntimeError("Encoder returned invalid or zero embeddings")
    return values / norms


def download_sample_images(count: int, seed: int) -> list[Image.Image]:
    dataset = load_dataset("phiyodr/coco2017", split="validation")
    licensed = dataset.filter(lambda row: int(row["license"]) in LICENSE_IDS_FOR_BENCHMARK)
    rows = [dict(licensed.shuffle(seed=seed).select(range(count))[i]) for i in range(count)]

    def fetch(row: dict[str, Any]) -> Image.Image:
        urls = [str(row["coco_url"]).replace("http://", "https://", 1), str(row["coco_url"])]
        last_error: Exception | None = None
        for url in dict.fromkeys(urls):
            try:
                response = requests.get(url, timeout=30)
                response.raise_for_status()
                with Image.open(BytesIO(response.content)) as image:
                    return image.convert("RGB")
            except Exception as error:  # noqa: BLE001 - retry alternate COCO URL scheme
                last_error = error
        raise RuntimeError(f"Could not download {row.get('file_name')}: {last_error}")

    images: list[Image.Image | None] = [None] * len(rows)
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = {pool.submit(fetch, row): index for index, row in enumerate(rows)}
        for future in as_completed(futures):
            images[futures[future]] = future.result()
    return [image for image in images if image is not None]


def session_options() -> ort.SessionOptions:
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    return options


def image_cosines(
    baseline_path: Path,
    candidate_path: Path,
    processor: CLIPImageProcessor,
    images: list[Image.Image],
) -> list[float]:
    pixels = processor(images=images, return_tensors="np")["pixel_values"]
    baseline = ort.InferenceSession(str(baseline_path), sess_options=session_options(), providers=["CPUExecutionProvider"])
    candidate = ort.InferenceSession(str(candidate_path), sess_options=session_options(), providers=["CPUExecutionProvider"])
    baseline_output = baseline.run([baseline.get_outputs()[0].name], {baseline.get_inputs()[0].name: pixels})[0]
    candidate_output = candidate.run([candidate.get_outputs()[0].name], {candidate.get_inputs()[0].name: pixels})[0]
    left = normalize(baseline_output)
    right = normalize(candidate_output)
    return np.sum(left * right, axis=1).astype(float).tolist()


def text_cosines(
    baseline_path: Path,
    candidate_path: Path,
    tokenizer: Any,
) -> list[float]:
    input_ids, attention_mask = tokenize_fixed_length(tokenizer, PROMPTS, 77)

    def run(path: Path) -> np.ndarray:
        session = ort.InferenceSession(str(path), sess_options=session_options(), providers=["CPUExecutionProvider"])
        names = {item.name for item in session.get_inputs()}
        feed = {"input_ids": input_ids}
        if "attention_mask" in names:
            feed["attention_mask"] = attention_mask
        return session.run([session.get_outputs()[0].name], feed)[0]

    left = normalize(run(baseline_path))
    right = normalize(run(candidate_path))
    return np.sum(left * right, axis=1).astype(float).tolist()


def quantize_candidate(
    source: Path,
    destination: Path,
    excluded_nodes: list[str],
    symmetric: bool,
) -> None:
    config = matmul_4bits_quantizer.DefaultWeightOnlyQuantConfig(
        block_size=128,
        is_symmetric=symmetric,
        accuracy_level=4,
        quant_format=quant_utils.QuantFormat.QOperator,
        op_types_to_quantize=("MatMul",),
        quant_axes=(("MatMul", 0),),
    )
    quantizer = matmul_4bits_quantizer.MatMul4BitsQuantizer(
        str(source),
        block_size=128,
        is_symmetric=symmetric,
        accuracy_level=4,
        nodes_to_exclude=excluded_nodes,
        algo_config=config,
    )
    quantizer.process()
    quantizer.model.save_model_to_file(str(destination), False)
    onnx.checker.check_model(onnx.load(str(destination)))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--fp32", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--tower", choices=("image", "text"), required=True)
    parser.add_argument("--processor", type=Path, required=True)
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--minimum-cosine", type=float, default=0.98)
    parser.add_argument("--image-samples", type=int, default=32)
    parser.add_argument("--seed", type=int, default=20261229)
    args = parser.parse_args()

    if not args.fp32.is_file():
        raise FileNotFoundError(args.fp32)
    args.output.parent.mkdir(parents=True, exist_ok=True)

    model = onnx.load(str(args.fp32))
    initializer_names = {item.name for item in model.graph.initializer}
    matmul_nodes = [
        node for node in model.graph.node
        if node.op_type == "MatMul" and len(node.input) > 1 and node.input[1] in initializer_names and node.name
    ]
    if not matmul_nodes:
        raise RuntimeError("No named MatMul nodes with constant weights were found.")

    all_names = [node.name for node in matmul_nodes]
    mlp_names = [
        node.name for node in matmul_nodes
        if any(part in node.name.lower() for part in ("mlp", "fc1", "fc2", "dense"))
    ]
    candidates: list[tuple[str, list[str], bool]] = []
    if mlp_names and len(mlp_names) < len(all_names):
        candidates.extend([
            ("mlp_only_symmetric", mlp_names, True),
            ("mlp_only_asymmetric", mlp_names, False),
        ])
    candidates.extend([
        ("all_matmul_symmetric", all_names, True),
        ("all_matmul_asymmetric", all_names, False),
    ])

    processor = CLIPImageProcessor.from_pretrained(args.processor)
    tokenizer = AutoTokenizer.from_pretrained(args.tokenizer)
    images = download_sample_images(args.image_samples, args.seed) if args.tower == "image" else []

    report: dict[str, Any] = {
        "tower": args.tower,
        "source_model": args.fp32.name,
        "source_bytes": args.fp32.stat().st_size,
        "minimum_cosine_threshold": args.minimum_cosine,
        "constant_weight_matmul_nodes": len(all_names),
        "mlp_matmul_nodes": len(mlp_names),
        "sample_count": len(images) if args.tower == "image" else len(PROMPTS),
        "candidates": [],
    }

    passing: list[tuple[float, Path, dict[str, Any]]] = []
    with tempfile.TemporaryDirectory(prefix=f"tinyclip-{args.tower}-q4-") as temp_dir:
        temp = Path(temp_dir)
        for name, included_names, symmetric in candidates:
            candidate_path = temp / f"{name}.onnx"
            excluded = [node_name for node_name in all_names if node_name not in set(included_names)]
            record: dict[str, Any] = {
                "variant": name,
                "quantized_node_count": len(included_names),
                "symmetric": symmetric,
                "block_size": 128,
                "accuracy_level": 4,
            }
            try:
                quantize_candidate(args.fp32, candidate_path, excluded, symmetric)
                if args.tower == "image":
                    cosines = image_cosines(args.fp32, candidate_path, processor, images)
                else:
                    cosines = text_cosines(args.fp32, candidate_path, tokenizer)
                size = candidate_path.stat().st_size
                reduction = (args.fp32.stat().st_size - size) / args.fp32.stat().st_size * 100.0
                record.update({
                    "onnx_checker": "passed",
                    "onnxruntime_cpu_execution": "passed",
                    "minimum_embedding_cosine": min(cosines),
                    "mean_embedding_cosine": float(np.mean(cosines)),
                    "quantized_bytes": size,
                    "size_reduction_percent": reduction,
                    "passes_screen": min(cosines) >= args.minimum_cosine,
                })
                if record["passes_screen"]:
                    passing.append((reduction, candidate_path, record))
            except Exception as error:  # noqa: BLE001 - preserve failed candidate diagnostics
                record.update({"passes_screen": False, "error": f"{type(error).__name__}: {error}"})
            report["candidates"].append(record)

        if passing:
            _, selected_path, selected_record = max(passing, key=lambda item: item[0])
            shutil.copy2(selected_path, args.output)
            report["selected_candidate"] = selected_record
            report["approval_status"] = "experimental_only; Android runtime and retrieval tests pending"
        else:
            shutil.copy2(args.fp32, args.output)
            report["selected_candidate"] = None
            report["approval_status"] = "fp32_fallback; no INT4 candidate passed the cosine screen"

    report["selected_bytes"] = args.output.stat().st_size
    report["selected_size_reduction_percent"] = (
        (args.fp32.stat().st_size - args.output.stat().st_size) / args.fp32.stat().st_size * 100.0
    )
    report_path = args.output.with_suffix(".validation.json")
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
