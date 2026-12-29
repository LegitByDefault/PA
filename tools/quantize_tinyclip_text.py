#!/usr/bin/env python3
"""Experimentally quantize TinyCLIP's text tower; keep the FP32 baseline intact.

The image tower is deliberately left untouched: dynamic INT8 quantization of
vision graphs can introduce ConvInteger operators unsupported by some Android
CPU runtime builds. This script tests a conservative MatMul/Gemm weight-only
quantization path for the text tower and verifies CPU execution plus embedding
cosine similarity against the FP32 graph. Passing is a screening result, not
Android compatibility or retrieval-quality approval.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoTokenizer


PROMPTS = [
    "a red motorcycle parked in grass",
    "a dog running through snow",
    "person wearing a yellow jacket near a lake",
    "sunset over mountains",
    "a boat tied to a wooden dock",
    "close-up of a black cat",
    "a blue car at night",
    "two people standing beside a truck",
]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--fp32", type=Path, required=True)
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--minimum-cosine", type=float, default=0.98)
    args = parser.parse_args()

    if not args.fp32.is_file():
        raise FileNotFoundError(args.fp32)
    if not args.tokenizer.is_dir():
        raise FileNotFoundError(args.tokenizer)
    args.output.parent.mkdir(parents=True, exist_ok=True)

    quantize_dynamic(
        model_input=str(args.fp32),
        model_output=str(args.output),
        weight_type=QuantType.QInt8,
        op_types_to_quantize=["MatMul", "Gemm"],
        per_channel=True,
        reduce_range=False,
    )
    graph = onnx.load(str(args.output))
    onnx.checker.check_model(graph)

    tokenizer = AutoTokenizer.from_pretrained(str(args.tokenizer), local_files_only=True)
    tokens = tokenizer(
        PROMPTS,
        padding="max_length",
        truncation=True,
        max_length=77,
        return_tensors="np",
    )
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    providers = ["CPUExecutionProvider"]
    fp32_session = ort.InferenceSession(str(args.fp32), sess_options=options, providers=providers)
    int8_session = ort.InferenceSession(str(args.output), sess_options=options, providers=providers)

    inputs = {
        "input_ids": tokens["input_ids"].astype(np.int64, copy=False),
        "attention_mask": tokens["attention_mask"].astype(np.int64, copy=False),
    }
    fp32_vectors = fp32_session.run(["text_embedding"], inputs)[0]
    int8_vectors = int8_session.run(["text_embedding"], inputs)[0]
    if not np.isfinite(int8_vectors).all():
        raise RuntimeError("Quantized text tower produced non-finite embeddings")
    if fp32_vectors.shape != int8_vectors.shape:
        raise RuntimeError(
            f"Embedding shape mismatch: fp32={fp32_vectors.shape}, int8={int8_vectors.shape}"
        )

    fp32_norm = fp32_vectors / np.maximum(np.linalg.norm(fp32_vectors, axis=1, keepdims=True), 1e-12)
    int8_norm = int8_vectors / np.maximum(np.linalg.norm(int8_vectors, axis=1, keepdims=True), 1e-12)
    cosine = np.sum(fp32_norm * int8_norm, axis=1)
    minimum = float(np.min(cosine))
    if minimum < args.minimum_cosine:
        raise RuntimeError(
            f"Quantized text embedding cosine {minimum:.6f} is below "
            f"the screening threshold {args.minimum_cosine:.6f}"
        )

    fp32_bytes = args.fp32.stat().st_size
    int8_bytes = args.output.stat().st_size
    report = {
        "fp32_model": str(args.fp32.name),
        "quantized_model": str(args.output.name),
        "quantization": "dynamic QInt8 weights for MatMul/Gemm; per_channel=true",
        "onnx_checker": "passed",
        "onnxruntime_cpu_execution": "passed",
        "prompt_count": len(PROMPTS),
        "minimum_embedding_cosine": minimum,
        "mean_embedding_cosine": float(np.mean(cosine)),
        "minimum_cosine_threshold": args.minimum_cosine,
        "fp32_bytes": fp32_bytes,
        "quantized_bytes": int8_bytes,
        "size_reduction_percent": (1.0 - int8_bytes / fp32_bytes) * 100.0,
        "approval_status": "experimental_only; Android and retrieval tests pending",
    }
    report_path = args.output.with_suffix(".validation.json")
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
