# Semantic visual-search acceptance plan

Do not approve a model based only on ImageNet classification accuracy. My Media needs text-to-media retrieval quality on ordinary personal-library content.

## Test corpus

Build a local, license-cleared test corpus with:
- 100-300 varied still images;
- short videos with identifiable events and objects at different points in the clip;
- animated GIFs with motion and multiple frames;
- distractors that share one query concept but not the full description.

Use public-domain or explicitly licensed assets only. Do not upload private user media or test embeddings to a remote service. Keep corpus labels and relevance judgments local to the test harness.

## Query set

Include single-concept, attribute, scene, action, and compositional queries:
- "red motorcycle"
- "truck on grass"
- "red motorcycle beside a truck in grass"
- "dog running through snow"
- "person wearing a yellow jacket near a lake"
- "blue car at night"
- "sunset over mountains"
- "a boat tied to a wooden dock"
- "close-up of a black cat"
- "someone opening a door"

Include variants with reordered terms, natural phrasing, synonyms, and partial matches. The exact example wording is illustrative; measure whether the model finds the correct visual content, not whether it memorizes these phrases.

## Relevance judgments

For each query, label each corpus item:
- 3 = all major concepts and attributes match;
- 2 = strong partial match (for example, right object and scene, but wrong color);
- 1 = weak partial match (one meaningful concept);
- 0 = irrelevant.

Evaluate photos, GIFs, and videos separately as well as together.

## Metrics and acceptance gates

Report:
- Precision@5 and Precision@10;
- Recall@10;
- nDCG@10 using graded relevance;
- per-media-type metrics;
- query latency after indexing;
- image indexing throughput and peak memory;
- model cold-start time and APK/install size.

Do not pick the model by one aggregate score alone. Review failures by query type, especially color/object binding, multiple-object composition, background/scenery, actions, and videos/GIFs.

Suggested initial quality gates (to be confirmed after baseline runs):
- nDCG@10 >= 0.70 overall on the curated corpus;
- Precision@5 >= 0.70 overall;
- no media type below 0.55 nDCG@10;
- no more than 2x performance difference between CPU-only devices in the target support range without a clear UI indication or adaptive indexing strategy.

These are provisional targets, not measured results.

## Search behavior

- Search should use the full phrase as a semantic query, not split it into mandatory filename tokens.
- Rank results by text/image embedding similarity; allow partial relevance instead of requiring every word to match.
- Combine all query concepts, but test whether one irrelevant adjective can suppress otherwise strong results.
- Use a relevance threshold only after calibration; never hide all plausible results because an arbitrary threshold is too high.
- Filename matching may be a secondary ranking signal and must not override strong visual matches.
- Results should include all indexed media types unless the user applies a type filter.
- Keep the gallery grid and album/folder navigation intact while showing semantic results.
- Display an indexing state and explain that new/changed files may need indexing before semantic search can find them.

## Video and GIF indexing

- For GIFs, sample a small set of frames across the animation duration, deduplicate near-identical frames, and aggregate frame similarity.
- For videos, sample representative frames across duration, with additional sampling around scene changes where feasible.
- Store per-item frame embeddings or a pooled embedding that preserves short-lived visual content.
- Test queries where the matching event appears only near the beginning, middle, or end.
- Never index video audio as a substitute for visual content unless a separate, explicit audio-search feature is later designed.

## Privacy and reliability checks

- Run tests with airplane mode enabled after installation and model packaging.
- Verify there is no runtime model download, remote inference, telemetry, or network permission in the final APK.
- Verify indexing resumes after app termination and does not repeatedly encode unchanged files.
- Verify deleted/moved media is removed or refreshed in the index.
- Verify partial media permissions and revoked folder grants are handled without crashes.
- Measure battery and thermal impact during large-library indexing; make indexing resumable and user-controllable.


## Current Android implementation status (2026-12-29)

- The SQLite catalog stores media metadata plus a normalized visual embedding and model fingerprint for each indexed item.
- Foreground gallery scans and the 12-hour WorkManager scan synchronize metadata incrementally. Scan-start ordering prevents an older overlapping scan from overwriting a newer result.
- Stale rows are removed only after complete image and video scans with full media-library permission. Partial/selected-media access does not purge unseen records.
- A battery-aware WorkManager pipeline processes pending embeddings in resumable batches of 24. It runs only on-device and does not request network access.
- Photos are decoded and embedded directly. Videos sample representative frames near the beginning, midpoint, and end. GIFs use Android ImageDecoder and AnimatedImageDrawable to sample the initial frame plus bounded offsets near 100 ms and 250 ms, with a bounded first-frame fallback if animated decoding fails. Frame vectors are averaged and normalized into one per-item embedding. The GIF smoke test verifies that at least two sampled frames differ, not merely that multiple bitmaps were returned.
- Unreadable/unsupported items are marked failed instead of being retried forever. Settings can retry skipped items and shows indexing state and current-batch progress.
- Gallery search now has Filename and Visual modes. Visual mode embeds the full description locally and ranks indexed items by cosine similarity; existing media-type and Favorites filters still apply. Results are limited to items already indexed.
- The model and tokenizer are bundled in the app. There is no runtime model download, remote inference, telemetry, or network permission.

### Current limitations and release gates

- Video/GIF sampling is currently limited to three representative frames. Scene-change detection and near-duplicate frame removal are not implemented.
- Mean pooling can dilute short-lived events. Per-frame similarity aggregation remains a possible improvement if the personal-library tests show missed transient content.
- The selected TinyCLIP 39M model leads the current COCO keyword and COLA compositional screens, but the COLA pair accuracy is only 41.4%; complex object relationships are not guaranteed.
- The curated 100-300 item personal-library corpus, graded relevance judgments, throughput, cold-start, memory, battery, and thermal measurements remain to be completed.
- Android ONNX inference is not yet verified; the instrumentation workflow is manual-only because hosted runner attempts did not start. The actual ARM64 phone test is also required before release.
- Keep the provisional quality gates above. Do not claim release acceptance from the COCO/COLA screens alone.

## Reproducible retrieval screen added

- A separate evaluation workflow now exports the pinned TinyCLIP 8M checkpoint and compares it with the previously exported 39M checkpoint on the same deterministic COCO validation subset.
- The screen uses COCO image-caption pairs, reports text-to-image and image-to-text Recall@1/5/10 plus median/mean rank, and records download failures and model labels.
- It is an initial retrieval screen, not a substitute for the planned graded personal-library corpus or device testing. Photos only are covered; video and GIF retrieval remain untested.


## Initial COCO image-caption retrieval screen (2026-12-29)

A deterministic 100-image sample from the COCO 2017 validation split was used with all five human captions per image (500 text queries). Both models used an FP32 image tower and the experimentally validated INT8 text tower. No image download failed.

| Metric | TinyCLIP 8M | TinyCLIP 39M |
|---|---:|---:|
| Image-to-text Recall@1 | 0.890 | 0.930 |
| Image-to-text Recall@5 | 1.000 | 0.980 |
| Image-to-text Recall@10 | 1.000 | 1.000 |
| Text-to-image Recall@1 | 0.744 | 0.830 |
| Text-to-image Recall@5 | 0.972 | 0.988 |
| Text-to-image Recall@10 | 0.990 | 0.996 |
| Text-to-image median rank | 1 | 1 |

This is a promising baseline, not the release acceptance test. COCO paired captions are not graded judgments of personal-library relevance and do not adequately isolate color/object binding or spatial relationships. A second screen uses the 210-pair COLA multiobjects split, where each pair swaps objects, attributes, or relations between two images and two captions. Both models are evaluated with pair accuracy requiring both assignments to rank correctly.


### Short-keyword and compositional follow-up results

The same COCO sample was transformed into short keyword queries by removing common filler words and retaining up to eight content words from each caption. Raw keyword phrases performed better than prefixing them with `a photo of`:

| Model | Raw keyword R@1 | Raw keyword R@5 | `a photo of` R@1 | `a photo of` R@5 |
|---|---:|---:|---:|---:|
| TinyCLIP 8M | 0.722 | 0.970 | 0.706 | 0.964 |
| TinyCLIP 39M | 0.812 | 0.986 | 0.800 | 0.988 |

COLA prompt-template comparison did not materially solve compositional matching. TinyCLIP 8M reached 33.3% pair accuracy / 62.9% individual assignment accuracy with `a photo showing`; TinyCLIP 39M performed best on raw captions at 42.9% pair accuracy / 68.1% individual assignment accuracy. Prompt prefixes should not be hard-coded as a universal improvement.

A third MIT-licensed candidate, TinyCLIP ViT-22M/32 + Text-10M, has been added to the evaluation pipeline. It is reported at 53.7% ImageNet top-1 and 1.9G MACs with a 114 MB checkpoint. Its export, tokenizer parity, image-preprocessing parity, COCO short-query retrieval, and COLA compositional results must pass before model selection.


## Expanded 500-image model comparison (2026-12-29)

The initial 100-image COCO screen was superseded by a deterministic 500-image sample (2,501 paired human captions; no image download failures). Short-keyword queries were derived from those captions by removing common filler words and retaining up to eight content words.

| Model | Keyword text-to-image R@1 | Keyword R@5 | Keyword R@10 | COLA pair accuracy | COLA per-image accuracy | Model graph bytes |
|---|---:|---:|---:|---:|---:|---:|
| TinyCLIP 8M | 50.5% | 81.7% | 91.0% | 32.9% | 63.8% | about 86.6 million |
| TinyCLIP 22M/32 | 53.8% | 84.5% | 93.3% | 36.2% | 62.1% | 214,570,959 |
| TinyCLIP 39M | 65.3% | 89.6% | 96.0% | 41.4% | 67.1% | 298,251,819 |

The 39M candidate is selected for the primary offline build because it leads both COCO short-keyword retrieval and the compositional COLA screen. Its image tower remains FP32; the text tower uses selective per-channel INT8 quantization. The selected text graph passed ONNX checker, ONNX Runtime CPU execution, and the 0.98 minimum embedding-cosine screen. This is the best tested quality, not a claim that it perfectly resolves fine-grained relationships: COLA pair accuracy is still 41.4%.

The model bundle is approximately 298.3 MB before Android runtime and APK overhead. The larger installation size is accepted for the primary build to retain the measured retrieval improvement. The 8M model remains the smaller alternative, but it is not the default. The 22M candidate was not selected because its quality gain over 8M was modest relative to its additional size.

## Current INT4 development build status (2026-12-29)

This update supersedes the earlier note that the Android app bundled the 298.3 MB FP32-image/INT8-text graph pair. The current development workflow packages the experimentally selected TinyCLIP 39M INT4 bundle (67,260,377-byte image graph plus 111,795,725-byte text graph; 179,056,102 bytes combined before tokenizer/runtime/app overhead).

The INT4 desktop evaluation passed ONNX checker and ONNX Runtime CPU execution. Against the FP32 reference, minimum embedding cosine was 0.97134 for the image tower (32 images; threshold 0.97) and 0.98422 for the text tower (32 prompts; threshold 0.98). The 500-image COCO test measured 63.77% / 89.16% / 95.76% raw-keyword text-to-image Recall@1/5/10. COLA pair accuracy was 39.52% on raw captions and 40.48% with the best tested prompt format. This remains an experimental model result, not a release quality guarantee.

The Android instrumentation smoke test previously exposed an Android regex-runtime incompatibility in ClipTokenizer (UNICODE_CHARACTER_CLASS unsupported); that flag was removed in a subsequent fix. Later attempts did not produce an inference result because the hosted runner did not start the job. The ONNX smoke workflow is manual-only to avoid repeatedly queuing unattended jobs. Android ONNX execution therefore remains unverified. The test checks extraction/hash verification, both ONNX sessions, image inference, still-image and GIF frame handling, and text inference. ARM64 phone testing is also required for real-device model load time, indexing throughput, search latency, memory, battery, and thermal behavior.

The current Android app's gallery, Favorites filter, thumbnail favorite stars, album/folder browsing, media viewer, playback, filename search, local embedding pipeline, and copy/move/rename/delete flows are implemented in source. They are not all release-accepted merely because the APK builds; file operations, permissions, large-library behavior, and visual retrieval still need device-level verification.
