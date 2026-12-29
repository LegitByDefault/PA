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


## Persistent local media catalog foundation

- The app now maintains a SQLite metadata catalog with media URI, display name, MIME type, added/modified timestamps, size, album/folder metadata, and media kind.
- Each scan updates only changed metadata rows. A changed file clears any prior embedding so future visual indexing can regenerate it; unchanged files retain their embedding column.
- The database includes nullable embedding/model fields for the later on-device search pipeline.
- A WorkManager periodic worker performs a local MediaStore scan every 12 hours while media access is available. The foreground gallery scan also synchronizes the catalog.
- Each scan captures its start timestamp before querying MediaStore. A transaction rejects scans whose start time is not newer than the last committed scan, preventing older concurrent scans from deleting or overwriting newer catalog state.
- Stale rows are deleted only when both image and video full-access permissions are present and both MediaStore collections were queried successfully. Partial/selected-media access never causes unseen records to be purged.
- Settings reports catalog size, pending embedding count, and last scan time. Embeddings are not generated yet; semantic search remains inactive.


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
