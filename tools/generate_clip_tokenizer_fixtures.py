#!/usr/bin/env python3
"""Generate golden CLIP BPE token fixtures for the Android tokenizer."""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from transformers import AutoTokenizer

from clip_tokenization import tokenize_fixed_length


PROMPTS = [
    "a red motorcycle parked in green grass",
    "blue car at night",
    "the cat's face, close-up!",
    "person wearing a yellow jacket near a lake",
    "two people standing beside a truck",
    "café on a street, 42 bikes",
    "a white dog running through snow; a red truck is parked near a barn",
    "SYKE452",
    "A long caption describing a photograph with several vehicles, people, trees, a distant mountain, a cloudy sky, and a small boat beside the shore.",
]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tokenizer", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    tokenizer = AutoTokenizer.from_pretrained(args.tokenizer)
    input_ids, attention_mask = tokenize_fixed_length(tokenizer, PROMPTS, 77)
    payload = {
        "model_id": "wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
        "context_length": 77,
        "padding_id": 0,
        "bos_token_id": int(tokenizer.bos_token_id),
        "eos_token_id": int(tokenizer.eos_token_id),
        "texts": PROMPTS,
        "input_ids": input_ids.tolist(),
        "attention_mask": attention_mask.tolist(),
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps({"fixture_count": len(PROMPTS), "context_length": 77, "padding_id": 0}, indent=2))


if __name__ == "__main__":
    main()
