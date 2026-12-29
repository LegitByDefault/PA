#!/usr/bin/env python3
"""Screen several conservative TinyCLIP text-tower INT8 variants.

The FP32 baseline is never modified. Only MatMul/Gemm weights are quantized;
the vision tower stays FP32. Every candidate is checked and executed with the
CPU provider, then compared with FP32 embeddings. This is a screening test,
not Android compatibility or retrieval-quality approval.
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


def normalized_rows(values: np.ndarray) -> np.ndarray:
    return values / np.maximum(np.linalg.norm(values, axis=1, keepdims=True), 1e-12)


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

    tokenizer = AutoTokenizer.from_pretrained(str(args.tokenizer), local_files_only=True)
    tokens = tokenizer(
        PROMPTS,
        padding="max_length",
        truncation=True,
        max_length=77,
        return_tensors="np",
    )
    inputs = {
        "input_ids": tokens["input_ids"].astype(np.int64, copy=False),
        "attention_mask": tokens["attention_mask"].astype(np.int64, copy=False),
    }
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    providers = ["CPUExecutionProvider"]
    fp32_session = ort.InferenceSession(str(args.fp32), sess_options=options, providers=providers)
    fp32_vectors = fp32_session.run(["text_embedding"], inputs)[0]
    if not np.isfinite(fp32_vectors).all():
        raise RuntimeError("FP32 baseline produced non-finite embeddings")
    fp32_norm = normalized_rows(fp32_vectors)

    candidates = []
    for weight_type, label in ((QuantType.QInt8, "qint8"), (QuantType.QUInt8, "quint8")):
        for per_channel in (True, False):
            candidate_path = args.output.with_name(
                f"{args.output.stem}_{label}_{'per_channel' if per_channel else 'per_tensor'}.onnx"
            )
            quantize_dynamic(
                model_input=str(args.fp32),
                model_output=str(candidate_path),
                weight_type=weight_type,
                op_types_to_quantize=["MatMul", "Gemm"],
                per_channel=per_channel,
                reduce_range=False,
            )
            graph = onnx.load(str(candidate_path))
            onnx.checker.check_model(graph)
            session = ort.InferenceSession(
                str(candidate_path), sess_options=options, providers=providers
            )
            actual = session.run(["text_embedding"], inputs)[0]
            if not np.isfinite(actual).all() or actual.shape != fp32_vectors.shape:
                raise RuntimeError(f"{label} per_channel={per_channel}: invalid output")
            cosine = np.sum(fp32_norm * normalized_rows(actual), axis=1)
            size_bytes = candidate_path.stat().st_size
            candidates.append({
                "file": candidate_path.name,
                "weight_type": label,
                "per_channel": per_channel,
                "onnx_checker": "passed",
                "onnxruntime_cpu_execution": "passed",
                "prompt_count": len(PROMPTS),
                "minimum_embedding_cosine": float(np.min(cosine)),
                "mean_embedding_cosine": float(np.mean(cosine)),
                "fp32_bytes": args.fp32.stat().st_size,
                "quantized_bytes": size_bytes,
                "size_reduction_percent": (1.0 - size_bytes / args.fp32.stat().st_size) * 100.0,
                "passes_screen": bool(np.min(cosine) >= args.minimum_cosine),
            })

    best = max(candidates, key=lambda item: item["minimum_embedding_cosine"])
    report = {
        "fp32_model": args.fp32.name,
        "minimum_cosine_threshold": args.minimum_cosine,
        "candidates": candidates,
        "best_candidate": best,
        "approval_status": (
            "experimental_only; Android and retrieval tests pending"
            if best["passes_screen"]
            else "no_candidate_passed; retain FP32 baseline"
        ),
    }
    report_path = args.output.with_suffix(".validation.json")
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))

    if not best["passes_screen"]:
        raise RuntimeError(
            f"No INT8 candidate met cosine threshold {args.minimum_cosine:.4f}; "
            f"best was {best['minimum_embedding_cosine']:.6f}. FP32 remains the baseline."
        )

    selected_path = args.output
    selected_path.write_bytes((args.output.parent / best["file"]).read_bytes())


if __name__ == "__main__":
    main()
