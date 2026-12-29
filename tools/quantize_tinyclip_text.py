#!/usr/bin/env python3
"""Screen selective TinyCLIP text-tower INT8 variants without changing FP32.

The earlier all-linear quantization damaged embedding fidelity. This version
keeps attention and the final text projection in FP32, and tests progressively
more conservative MLP-only quantization. No candidate is approved unless every
screen prompt clears the configured cosine threshold.
"""
from __future__ import annotations

import argparse
import json
import shutil
import tempfile
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoTokenizer
from clip_tokenization import tokenize_fixed_length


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


def candidate_specs(model: onnx.ModelProto):
    """Return explicit node sets, leaving sensitive attention/projection ops FP32."""
    linear_nodes = [
        node.name for node in model.graph.node
        if node.op_type in {"MatMul", "Gemm"} and node.name
    ]
    mlp_nodes = [
        node.name for node in model.graph.node
        if node.op_type in {"MatMul", "Gemm"}
        and node.name
        and "mlp" in node.name.lower()
        and any(part in node.name.lower() for part in ("fc1", "fc2", "dense", "c_fc", "c_proj"))
    ]
    fc2_nodes = [
        node.name for node in model.graph.node
        if node.op_type in {"MatMul", "Gemm"}
        and node.name
        and "mlp" in node.name.lower()
        and ("fc2" in node.name.lower() or "c_proj" in node.name.lower())
    ]
    specs = []
    # Keep the old broad variants as reference points, not preferred choices.
    for weight_type, label in ((QuantType.QInt8, "qint8"), (QuantType.QUInt8, "quint8")):
        for per_channel in (True, False):
            specs.append((f"all_{label}_{'per_channel' if per_channel else 'per_tensor'}",
                          weight_type, per_channel, linear_nodes))
    if mlp_nodes:
        for per_channel in (True, False):
            specs.append((f"mlp_only_qint8_{'per_channel' if per_channel else 'per_tensor'}",
                          QuantType.QInt8, per_channel, mlp_nodes))
    if fc2_nodes:
        specs.append(("mlp_fc2_only_qint8_per_channel",
                      QuantType.QInt8, True, fc2_nodes))
    # Probe each MLP MatMul/Gemm independently. A single sensitive layer can
    # dominate embedding drift; broad groups conceal that information.
    for index, node_name in enumerate(mlp_nodes):
        specs.append((f"mlp_node_{index:02d}_qint8_per_channel",
                      QuantType.QInt8, True, [node_name]))
    return specs, len(linear_nodes), len(mlp_nodes), len(fc2_nodes)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--fp32", type=Path, required=True)
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--minimum-cosine", type=float, default=0.98)
    parser.add_argument(
        "--allow-fp32-fallback",
        action="store_true",
        help="Copy the FP32 baseline to output when no INT8 candidate passes the cosine screen.",
    )
    args = parser.parse_args()

    if not args.fp32.is_file():
        raise FileNotFoundError(args.fp32)
    if not args.tokenizer.is_dir():
        raise FileNotFoundError(args.tokenizer)
    args.output.parent.mkdir(parents=True, exist_ok=True)

    tokenizer = AutoTokenizer.from_pretrained(str(args.tokenizer), local_files_only=True)
    input_ids, attention_mask = tokenize_fixed_length(tokenizer, PROMPTS, 77)
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    providers = ["CPUExecutionProvider"]
    fp32_session = ort.InferenceSession(str(args.fp32), sess_options=options, providers=providers)
    available_inputs = {item.name for item in fp32_session.get_inputs()}
    inputs = {"input_ids": input_ids}
    if "attention_mask" in available_inputs:
        inputs["attention_mask"] = attention_mask
    fp32_vectors = fp32_session.run(["text_embedding"], inputs)[0]
    if not np.isfinite(fp32_vectors).all():
        raise RuntimeError("FP32 baseline produced non-finite embeddings")
    fp32_norm = normalized_rows(fp32_vectors)

    source_graph = onnx.load(str(args.fp32))
    specs, linear_count, mlp_count, fc2_count = candidate_specs(source_graph)
    if not specs:
        raise RuntimeError("No quantizable MatMul/Gemm nodes were found in the text graph")

    candidates = []
    with tempfile.TemporaryDirectory(prefix="tinyclip-quant-", dir=args.output.parent) as temp_dir:
        temp_root = Path(temp_dir)
        for label, weight_type, per_channel, nodes in specs:
            if not nodes:
                continue
            candidate_path = temp_root / f"{label}.onnx"
            quantize_dynamic(
                model_input=str(args.fp32),
                model_output=str(candidate_path),
                weight_type=weight_type,
                op_types_to_quantize=["MatMul", "Gemm"],
                nodes_to_quantize=nodes,
                per_channel=per_channel,
                reduce_range=False,
            )
            graph = onnx.load(str(candidate_path))
            onnx.checker.check_model(graph)
            session = ort.InferenceSession(str(candidate_path), sess_options=options, providers=providers)
            actual = session.run(["text_embedding"], inputs)[0]
            if not np.isfinite(actual).all() or actual.shape != fp32_vectors.shape:
                raise RuntimeError(f"{label}: invalid output")
            cosine = np.sum(fp32_norm * normalized_rows(actual), axis=1)
            size_bytes = candidate_path.stat().st_size
            minimum = float(np.min(cosine))
            candidates.append({
                "variant": label,
                "quantized_node_names": nodes,
                "quantized_node_count": len(nodes),
                "onnx_checker": "passed",
                "onnxruntime_cpu_execution": "passed",
                "prompt_count": len(PROMPTS),
                "minimum_embedding_cosine": minimum,
                "mean_embedding_cosine": float(np.mean(cosine)),
                "fp32_bytes": args.fp32.stat().st_size,
                "quantized_bytes": size_bytes,
                "size_reduction_percent": (1.0 - size_bytes / args.fp32.stat().st_size) * 100.0,
                "passes_screen": minimum >= args.minimum_cosine,
            })

        # Combine individually safe MLP layers in descending single-layer
        # fidelity order. Each cumulative model starts from the FP32 baseline.
        single_layer_passes = sorted(
            (item for item in candidates
             if item["variant"].startswith("mlp_node_") and item["passes_screen"]),
            key=lambda item: item["minimum_embedding_cosine"],
            reverse=True,
        )
        cumulative_nodes = []
        for item in single_layer_passes:
            cumulative_nodes.extend(item["quantized_node_names"])
            if len(cumulative_nodes) < 2:
                continue
            label = f"mlp_cumulative_{len(cumulative_nodes):02d}_qint8_per_channel"
            candidate_path = temp_root / f"{label}.onnx"
            quantize_dynamic(
                model_input=str(args.fp32),
                model_output=str(candidate_path),
                weight_type=QuantType.QInt8,
                op_types_to_quantize=["MatMul", "Gemm"],
                nodes_to_quantize=cumulative_nodes,
                per_channel=True,
                reduce_range=False,
            )
            graph = onnx.load(str(candidate_path))
            onnx.checker.check_model(graph)
            session = ort.InferenceSession(str(candidate_path), sess_options=options, providers=providers)
            actual = session.run(["text_embedding"], inputs)[0]
            if not np.isfinite(actual).all() or actual.shape != fp32_vectors.shape:
                raise RuntimeError(f"{label}: invalid output")
            cosine = np.sum(fp32_norm * normalized_rows(actual), axis=1)
            size_bytes = candidate_path.stat().st_size
            minimum = float(np.min(cosine))
            candidates.append({
                "variant": label,
                "quantized_node_names": list(cumulative_nodes),
                "quantized_node_count": len(cumulative_nodes),
                "onnx_checker": "passed",
                "onnxruntime_cpu_execution": "passed",
                "prompt_count": len(PROMPTS),
                "minimum_embedding_cosine": minimum,
                "mean_embedding_cosine": float(np.mean(cosine)),
                "fp32_bytes": args.fp32.stat().st_size,
                "quantized_bytes": size_bytes,
                "size_reduction_percent": (1.0 - size_bytes / args.fp32.stat().st_size) * 100.0,
                "passes_screen": minimum >= args.minimum_cosine,
            })

        passing = [item for item in candidates if item["passes_screen"]]
        highest_similarity = max(candidates, key=lambda item: item["minimum_embedding_cosine"])
        selected = max(passing, key=lambda item: (item["size_reduction_percent"], item["minimum_embedding_cosine"])) if passing else None
        best = selected or highest_similarity
        report = {
            "fp32_model": args.fp32.name,
            "minimum_cosine_threshold": args.minimum_cosine,
            "graph_node_counts": {
                "linear_matmul_gemm": linear_count,
                "mlp_fc1_fc2_dense": mlp_count,
                "mlp_fc2": fc2_count,
            },
            "candidates": candidates,
            "best_candidate": best,
            "selected_candidate": selected,
            "highest_similarity_candidate": highest_similarity,
            "approval_status": (
                "experimental_only; Android and retrieval tests pending"
                if passing else (
                    "fp32_fallback; no INT8 candidate passed the cosine screen"
                    if args.allow_fp32_fallback else "no_candidate_passed; retain FP32 baseline"
                )
            ),
        }
        report_path = args.output.with_suffix(".validation.json")
        report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(report, indent=2))
        if passing:
            selected_path = temp_root / f"{selected['variant']}.onnx"
            shutil.copy2(selected_path, args.output)

    if not passing:
        if args.allow_fp32_fallback:
            shutil.copy2(args.fp32, args.output)
            print(
                f"No INT8 candidate met cosine threshold {args.minimum_cosine:.4f}; "
                "copied the FP32 baseline to the selected output."
            )
        else:
            raise RuntimeError(
                f"No selective INT8 candidate met cosine threshold {args.minimum_cosine:.4f}; "
                f"best was {best['minimum_embedding_cosine']:.6f}. FP32 remains the baseline."
            )


if __name__ == "__main__":
    main()
