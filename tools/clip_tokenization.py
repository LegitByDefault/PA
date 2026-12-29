"""CLIP-compatible fixed-length tokenization with OpenCLIP zero padding."""
from __future__ import annotations

from typing import Any

import numpy as np


def tokenize_fixed_length(
    tokenizer: Any,
    texts: list[str],
    max_length: int = 77,
) -> tuple[np.ndarray, np.ndarray]:
    """Tokenize without tokenizer padding, then pad IDs with OpenCLIP's zero token."""
    encoded = tokenizer(
        texts,
        padding=False,
        truncation=True,
        max_length=max_length,
        return_tensors=None,
    )
    rows = encoded["input_ids"]
    input_ids = np.zeros((len(rows), max_length), dtype=np.int64)
    attention_mask = np.zeros((len(rows), max_length), dtype=np.int64)
    for index, row in enumerate(rows):
        ids = list(row[:max_length])
        input_ids[index, :len(ids)] = ids
        attention_mask[index, :len(ids)] = 1
    return input_ids, attention_mask
