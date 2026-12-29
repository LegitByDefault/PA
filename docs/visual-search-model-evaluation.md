# Offline Visual Search: Model Evaluation

Status: research in progress. No model has been approved for release or integrated into the app yet.

## Product requirement

Search must understand natural-language descriptions of locally stored photos, GIFs, and videos. It must rank relevant media even when filenames contain none of the query terms. Queries may combine objects, colors, scenery, locations, and activities (for example, "red motorcycle truck grass"). This is semantic image-text retrieval, not filename search or a fixed-label classifier.

Runtime requirements:
- All inference, tokenization, embeddings, and ranking happen on the device.
- Bundle model weights and tokenizer with the installable app; no first-run model download.
- No Google ML Kit, Play Services inference, remote API, telemetry, or network permission.
- Index locally and incrementally; do not repeatedly re-encode unchanged media.
- Include photos, representative frames from videos, and representative frames from animated GIFs.
- Persist normalized embeddings locally and rank by cosine similarity (dot product after L2 normalization).

## Candidate comparison

| Candidate | Published size / quality information | License reported upstream | Assessment |
|---|---|---|---|
| Google SigLIP 2 Base/224 | Strong general-purpose image-text retrieval model. Available ONNX exports vary substantially: one split fp16 export is about 751 MB; int8 vision and text exports are about 378 MB combined, plus a large tokenizer. | Apache-2.0 | Promising quality, but currently too large for the preferred bundled-app footprint. Need verify the exact artifact and tokenizer before considering. |
| TinyCLIP ViT-39M/16 Text-19M | One ONNX INT8 export is listed at about 84.7 MB, tokenizer.json about 3.64 MB (the full repository is about 1.12 GB because it contains multiple alternate model exports). The upstream TinyCLIP checkpoint's Hugging Face card declares MIT. Published ImageNet top-1 is 63.5%. | MIT | Best current size/quality candidate to test. Android CPU operator compatibility and retrieval quality still need validation. |
| Apple MobileCLIP-S0 | 216 MB PyTorch checkpoint; reported 67.8% ImageNet zero-shot top-1 and 58.1% average across 38 datasets. Apple publishes Core ML exports, not an Android-ready ONNX package. | Apple AML Research License (not MIT); do not bundle in a general public release without confirming rights. | Strong mobile-performance reference, but license and Android export make it unsuitable as the default candidate without written permission/clear terms. |
| TinyCLIP ViT-8M/16 Text-3M | ONNX int8 export about 24.3 MB, tokenizer about 2.22 MB. Published ImageNet top-1 is 41.1%. | MIT | Very compact, but classification score suggests a material quality compromise for the requested broad natural-language search. Do not select based on size alone. |

Important caveats:
- The original TinyCLIP checkpoint and official TinyCLIP source repository declare MIT. The third-party ONNX export repository is an automatically generated conversion and does not clearly declare its own license in its model card. Preferred path: export the MIT-licensed original checkpoint ourselves using a reproducible conversion script, bundle the original tokenizer assets, preserve the MIT notice, and record hashes. Do not silently redistribute the third-party converted ONNX file while its license provenance is unclear.
- Apple MobileCLIP-S0 is a potentially stronger mobile architecture, but its weights are under Apple's AML Research License rather than MIT; its official Core ML export is not an Android deployment artifact. It is a comparison reference only unless redistribution and use rights are confirmed.
- ImageNet top-1 accuracy is not an image-retrieval benchmark. It is only a rough model-capacity signal.
- A Hugging Face model card or converted ONNX export's declared license is not a substitute for checking the original model, weights, tokenizer, and conversion provenance separately.
- ONNX quantization can produce operators that are absent from the Android CPU runtime. An existing Android TinyCLIP proof-of-concept reports that dynamic INT8 vision graphs using `ConvInteger` fail on its ONNX Runtime Android CPU build; it instead uses an FP32 vision tower and INT8 text tower. Do not assume an INT8 export will run.
- SigLIP 2 exports have conflicting reported sizes between repositories. Validate the exact downloadable files and hashes rather than trusting a summary that says roughly 110 MB.

## Android deployment findings

ONNX Runtime has an official Android package and supports CPU inference by default, with NNAPI and XNNPACK options. Official guidance says accelerator performance is model- and device-specific; benchmark the actual graph on physical hardware. A custom/minimal runtime can reduce APK size, but requires deriving the required operator set from the selected model and validating it.

A public Android proof-of-concept demonstrates the overall architecture using TinyCLIP, ONNX Runtime, ONNX Runtime Extensions, Room, and WorkManager:
- background MediaStore indexing;
- image encoder generates normalized embeddings;
- Room stores media IDs and embedding blobs;
- text encoder embeds each submitted query;
- cosine ranking returns local content URIs;
- all inference and search run offline.

That proof-of-concept is useful architectural evidence, not proof that its smaller model meets My Media's quality target. Its GitHub repository currently declares no license, so its source code must not be copied into My Media unless its author grants permission or a compatible license is added. Treat it as a design reference only.

## Reproducible conversion groundwork

- Added `tools/export_tinyclip_onnx.py` to export the original TinyCLIP checkpoint into separate image/text ONNX embedding towers and save tokenizer and processor assets.
- The exporter pins the original Hugging Face model snapshot (`c283bc6e4a503c2c0723d2921ec0251b74433861`), validates both ONNX graphs with the ONNX checker, compares both PyTorch encoder outputs with the Transformers reference implementation, checks finite values and projection dimensions, and records the source revision in `EXPORT_INFO.txt`.
- Pinned the export environment in `tools/requirements-export.txt` and added the upstream TinyCLIP MIT notice at `third_party/TinyCLIP-LICENSE.txt`.
- The exporter has now been executed against the pinned original checkpoint in GitHub Actions (commit `11772cd9378644384b952bf629c52ef6188cbeb3`). Both FP32 ONNX towers passed ONNX checker validation, PyTorch-reference parity, ONNX Runtime CPU execution, and ONNX Runtime/PyTorch parity.
- The exported image graph is 154,550,206 bytes and the text graph is 178,169,228 bytes. The complete uploaded artifact (including tokenizer/processor assets and export metadata) is 195,105,288 bytes compressed. The workflow artifact is [available here](https://github.com/LegitByDefault/PA/actions/runs/52432213308) and is retained for 14 days from upload.
- This validates reproducible FP32 conversion and desktop CPU execution only. The roughly 333 MB of uncompressed model graphs are too large to bundle without further size/performance work; the model has not been quantized, run in ONNX Runtime Android, benchmarked on a phone, or approved for integration.

## Required validation before model selection

1. Verify original checkpoint, conversion repository, tokenizer, and runtime licenses; include notices in the app.
2. Download exact candidate artifacts in a controlled build/research environment; record SHA-256 hashes and actual byte sizes.
3. Inspect ONNX inputs, outputs, opset, external tensor data, and operators.
4. Run model parity tests against the original checkpoint and verify image/text embeddings share the same projection space.
5. Test ONNX Runtime Android CPU execution on API 29+; test NNAPI opportunistically but retain a reliable CPU fallback.
6. Benchmark model load memory, per-image inference time, indexing throughput, query latency, battery/thermal behavior, and APK size.
7. Evaluate retrieval on representative mixed queries, including multi-concept combinations and partial matches. Compare TinyCLIP 39M against SigLIP 2 where practical.
8. Only then select and bundle the model. No cloud download or user-managed model install is acceptable for the final app.

## Planned indexing and search design

- Use Room for persistent media metadata and embeddings, keyed by stable MediaStore IDs/URIs plus modification metadata.
- Use WorkManager for resumable incremental indexing with progress and sensible battery/charging constraints; keep the app usable while indexing.
- Re-index only new or changed media. Remove stale rows when source media disappears or access is revoked.
- Store embeddings as compact float arrays (512 dimensions = 2,048 bytes per media item; 768 dimensions = 3,072 bytes).
- For videos and GIFs, sample a small number of representative frames locally and combine their embeddings (initially max/mean similarity or normalized pooled embedding); test temporal coverage so short events are not missed.
- Embed the full natural-language query locally and rank all indexed media by cosine similarity. Add query decomposition/prompt expansion only if evaluation shows it improves multi-object and attribute matching without hurting precision.
- Keep filename search as an optional secondary signal, never as a substitute for visual understanding.

## Sources reviewed

- [Google SigLIP 2 Base/224 model card](https://huggingface.co/google/siglip2-base-patch16-224)
- [SigLIP 2 ONNX model and exported variants](https://huggingface.co/onnx-community/siglip2-base-patch16-224-ONNX/tree/main/onnx)
- [SigLIP 2 ONNX CPU export candidate](https://huggingface.co/diegohh/siglip2-base-patch16-224)
- [TinyCLIP 39M/16 ONNX variants and exact listed file sizes](https://huggingface.co/onnx-community/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M-ONNX/tree/main/onnx)
- [Original TinyCLIP checkpoint with MIT license declaration](https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M)
- [TinyCLIP 8M/16 ONNX variants](https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/tree/main/onnx)
- [TinyCLIP model zoo and reported ImageNet scores](https://github.com/wkcn/TinyCLIP)
- [Apple MobileCLIP-S0 model card, metrics, and license](https://huggingface.co/apple/MobileCLIP-S0)
- [Android semantic-search proof of concept and implementation notes](https://github.com/agup0009Synchronoss/edge_semantic_search)
- [ONNX Runtime mobile deployment guidance](https://onnxruntime.ai/docs/tutorials/mobile/)
- [ONNX Runtime Android and NNAPI documentation](https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html)


## Latest cumulative text-tower quantization experiment (2026-12-29)

- The reproducible workflow screens cumulative prefixes of individually passing MLP MatMul/Gemm quantization candidates, beginning with the highest-similarity layers.
- The selected cumulative candidate quantized 11 MLP nodes, passed ONNX checker validation and ONNX Runtime CPU execution, and achieved minimum embedding cosine **0.9995183** across the 8-prompt screen (mean **0.9996656**).
- The text graph decreased from **178,169,228 bytes** to **143,701,613 bytes**, a **19.345%** reduction. The highest-similarity single-node candidate retained 0.9999952 minimum cosine but reduced size only 1.733%.
- The workflow selected the larger 19.345% reduction candidate because it passed the 0.98 screening threshold with substantial margin. This is still an experimental desktop CPU result, not a retrieval-quality evaluation or Android compatibility result.
- With the FP32 image graph still 154,550,206 bytes, the two graph files total approximately **298 MB** before tokenizer/runtime/app overhead. That is still too large to approve for bundled Android use. Vision-tower compression and smaller-model evaluation remain open.
- Successful validation run: [TinyCLIP export validation #12](https://github.com/LegitByDefault/PA/actions/runs/52443165305). Artifact is retained for 14 days from upload.


## TinyCLIP 8M export result (2026-12-29)

- The original MIT-licensed `wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M` checkpoint was exported at pinned revision `78ba87575a35049b13759cca5756ca2c7683daa9` into separate image and text ONNX towers.
- ONNX checker, PyTorch reference parity, and ONNX Runtime CPU execution passed for both towers. Selective text-tower INT8 quantization also passed CPU execution and the 0.98 embedding-cosine screen.
- Measured graph sizes: image FP32 **33,276,100 bytes**; text FP32 **60,742,487 bytes**; selected text INT8 **53,322,425 bytes**. The 8M model's text quantization reduced size by approximately **12.7%** while retaining minimum cosine **0.9956** across the screening prompts.
- The uploaded export artifact is **88,458,037 bytes** compressed. This is an export and CPU-execution result only; it does not prove Android runtime compatibility or acceptable retrieval quality.
- Upstream reports 41.1% ImageNet top-1 for TinyCLIP 8M versus 63.5% for the 39M variant. ImageNet classification accuracy is not a direct retrieval score, but the gap is a warning against selecting the 8M model based on footprint alone.
- A deterministic COCO caption-retrieval screen has been added to compare both models on the same 100-image validation sample. It reports bidirectional Recall@K and rank metrics; results must be reviewed before any model is approved.


## COCO retrieval screen results (2026-12-29)

The 8M and 39M candidates were evaluated on the same deterministic sample of 100 COCO 2017 validation images and 500 human captions. Both used an FP32 image tower and the selective INT8 text tower. All 100 images downloaded successfully.

| Metric | TinyCLIP 8M | TinyCLIP 39M |
|---|---:|---:|
| Image-to-text Recall@1 | 89.0% | 93.0% |
| Image-to-text Recall@5 | 100% | 98.0% |
| Image-to-text Recall@10 | 100% | 100% |
| Text-to-image Recall@1 | 74.4% | 83.0% |
| Text-to-image Recall@5 | 97.2% | 98.8% |
| Text-to-image Recall@10 | 99.0% | 99.6% |

The 39M model has the higher top-1 text-to-image score, while the 8M model is close at Recall@5 with substantially smaller graph files. This small paired-caption benchmark does not establish compositional retrieval quality or performance on personal photos. The 210-pair COLA multiobjects test has been added to measure correct matching when objects, attributes, and spatial relations are swapped between image/caption pairs. No model is approved until that result, broader corpus testing, and Android runtime validation are reviewed.


## Short-keyword and compositional results (2026-12-29)

The 100-image COCO screen was also evaluated with short keyword queries derived from the paired captions (common filler words removed; up to eight content words retained). Raw keyword queries outperformed the `a photo of` prefix on top-1 retrieval for both candidates:

| Metric | TinyCLIP 8M | TinyCLIP 39M |
|---|---:|---:|
| Raw keyword Recall@1 | 72.2% | 81.2% |
| Raw keyword Recall@5 | 97.0% | 98.6% |
| `a photo of` keyword Recall@1 | 70.6% | 80.0% |
| `a photo of` keyword Recall@5 | 96.4% | 98.8% |

The COLA multiobjects benchmark revealed a harder weakness. TinyCLIP 8M achieved 31.0% pair accuracy and 61.9% per-image assignment accuracy on raw captions; TinyCLIP 39M achieved 42.9% and 68.1%, respectively. Prefix variants changed these results only marginally (best 8M pair accuracy 33.3%; best 39M 42.9%). This is not strong enough to approve either model without further evaluation.

## Additional candidate: TinyCLIP 22M/32 + Text-10M

The MIT-licensed TinyCLIP auto-pruned ViT-22M/32 + Text-10M LAION-400M checkpoint is now in the evaluation pipeline. Its model-zoo listing reports 53.7% ImageNet top-1, 1.9G MACs, and a 114 MB checkpoint. The source repository and checkpoint are pinned; the exporter verifies OpenCLIP/Hugging Face tokenizer parity, image-preprocessing parity, PyTorch/ONNX output parity, and ONNX Runtime CPU execution. The candidate will be compared with 8M and 39M on identical COCO and COLA samples. It is not selected yet.


## Final candidate selection after 500-image evaluation

A larger, deterministic COCO validation sample of 500 images and 2,501 human captions was evaluated with short keyword queries. The 210-pair COLA multiobjects set was evaluated separately.

| Model | COCO keyword R@1 | COCO keyword R@5 | COCO keyword R@10 | COLA pair accuracy | COLA per-image accuracy | Image + text graph size |
|---|---:|---:|---:|---:|---:|---:|
| TinyCLIP 8M | 50.5% | 81.7% | 91.0% | 32.9% | 63.8% | ~86.6 MB |
| TinyCLIP 22M/32 + Text-10M | 53.8% | 84.5% | 93.3% | 36.2% | 62.1% | 214.6 MB |
| TinyCLIP 39M/16 + Text-19M | **65.3%** | **89.6%** | **96.0%** | **41.4%** | **67.1%** | 298.3 MB |

**Selected for the primary offline build: TinyCLIP-ViT-39M-16-Text-19M-YFCC15M.** It has the strongest measured retrieval and compositional results. The 8M model is substantially smaller but loses about eight percentage points of COCO keyword Recall@5. The 22M candidate is larger than 8M without a large enough retrieval gain to justify the added footprint.

The selected graph bundle consists of a 154,550,206-byte FP32 image tower and a 143,701,613-byte selectively quantized INT8 text tower. The text tower passed the strict minimum cosine threshold, ONNX validation, and ONNX Runtime CPU execution. The resulting 298,251,819 bytes of model graphs are a substantial app-size cost; the primary build accepts that cost for the better measured retrieval quality. Fine-grained attribute and relation matching remains imperfect, as shown by the COLA score, and must be explained in Help.

## Current bundled INT4 candidate (2026-12-29)

This section supersedes the earlier 298.3 MB FP32-image/INT8-text size summary for the current Android development build. The Android build now packages the experimentally selected TinyCLIP 39M INT4 towers from the successful validation artifact produced by workflow run 52456834004.

- Image tower: symmetric block-size-128 INT4 quantization of the 24 MLP MatMul nodes; 67,260,377 bytes (56.48% smaller than FP32). ONNX checker and ONNX Runtime desktop CPU execution passed. Minimum image-embedding cosine against FP32 was 0.97134 over 32 sample images, just above the 0.97 screening threshold.
- Text tower: symmetric block-size-128 INT4 quantization of all 37 constant-weight MatMul nodes; 111,795,725 bytes (37.25% smaller than FP32). ONNX checker and ONNX Runtime desktop CPU execution passed. Minimum text-embedding cosine against FP32 was 0.98422 over 32 prompts, above the 0.98 screening threshold.
- Combined graph size: 179,056,102 bytes (about 179.1 MB), excluding tokenizer, processor assets, ONNX Runtime, and the rest of the APK.
- On the deterministic 500-image COCO validation sample (2,501 paired captions), INT4 text-to-image raw-keyword Recall@1/5/10 was 63.77% / 89.16% / 95.76%. The "a photo of" keyword variant scored 63.97% / 89.56% / 96.24%.
- On the 210-pair COLA multi-object test, raw-caption pair accuracy was 39.52% and per-image assignment accuracy was 65.48%. The best tested "a photo showing" prompt reached 40.48% pair accuracy and 66.43% per-image accuracy.

The candidate is bundled in the Android development APK, but its validation report still labels it experimental pending Android runtime validation. The Android emulator smoke test must complete model extraction, image-session and text-session creation, image inference, still-image/GIF embedding, and text inference. A successful emulator run still does not replace ARM64 phone testing, personal-library retrieval evaluation, or cold-start/memory/thermal measurements. Do not describe the model as release-approved until those gates pass.
