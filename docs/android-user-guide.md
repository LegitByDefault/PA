# My Media for Android — user guide

## First launch

1. Open My Media and grant access to the photos and videos you want it to display.
2. Android 14 and later can grant access to selected photos/videos only. My Media works with that selection; it cannot display media Android has not made available.
3. For a complete library view, choose Android's option to allow access to all photos and videos.
4. The gallery reads the original media through MediaStore. It does not import or duplicate your photos or videos.

## Browse the library

- **All** shows accessible photos, videos, and GIFs.
- **Photos**, **Videos**, and **GIFs** narrow the gallery by media type.
- **Favorites** shows only items you have marked as favorites.
- **Albums** groups accessible media by the album/bucket information Android reports.
- **Folders** groups media by its relative storage path.
- Use the sort control to order by newest, oldest, or filename.
- Open an image for the full-screen viewer. Videos use the in-app player; GIFs play as animations.

## Filename search

1. Leave search mode set to **Filename**.
2. Enter part of a filename.
3. Apply the media-type or Favorites filter if needed.

Filename search does not inspect image contents.

## Visual search

1. Switch search mode to **Visual**.
2. Enter a description, such as 'red motorcycle in green grass'.
3. Tap **Search contents**.
4. My Media embeds the description locally and ranks the media that already has an indexed visual embedding.
5. Use the media-type or Favorites filter to narrow the ranked results.

Visual search is best-effort. It may miss small objects, unusual viewpoints, text in images, or complex relationships between objects. A short, concrete description is usually easier to match than a long narrative. Results are limited to indexed media; a newly added file may not appear until it has been scanned and embedded.

The first visual search may take longer because the bundled model has to be loaded. The model, tokenizer, query, and media processing stay on the device. There is no model download or remote search.

## Favorites

Use the favorite control in the media viewer to add or remove an item from Favorites. Favorite state is stored locally on this device and does not modify the original media file.

## Copy, move, rename, and delete

### Choose a destination folder

1. Open **Settings**.
2. Choose the destination-folder option.
3. Select a folder in Android's system folder picker.
4. Approve persistent access when Android asks.

The selected folder is used for Copy and Move. You can change or clear it later in Settings.

### Copy

1. Open the item in the viewer.
2. Choose **Copy**.
3. Confirm the operation.

My Media streams the original into a new file in the selected destination. It rejects a same-name collision and removes an incomplete destination file if copying fails. The original is not changed.

### Move

1. Open the item in the viewer.
2. Choose **Move**.
3. Confirm the operation.
4. If Android requests permission to delete the original, review and approve it.

Move is deliberately copy-first. The destination copy is created before My Media asks Android to authorize deletion of the original. If deletion is declined or unavailable, the original is retained and the destination copy remains; remove either copy yourself if that is not what you want.

### Rename and delete

Rename and delete use Android's media write/delete authorization where required. If Android asks for approval, the change is not completed until it is granted. Deleting an item removes the original media; it is not just hidden from the gallery.

## Local visual index

The catalog stores file metadata and normalized visual embeddings in the app's private SQLite database.

- After the initial full catalog build, app-open refreshes and the 12-hour background check use MediaStore generation checkpoints on Android 11+ devices with a single external media volume. They query only new or modified rows and keep the existing catalog available while the refresh runs. Android 10 and devices with multiple external volumes use a full-scan fallback.
- A weekly background full reconciliation removes records for files deleted since the last reconciliation. Android's generation API does not provide a deletion feed, so deletions are reconciled separately rather than forcing a full scan every time the app opens.
- **Index now** forces a full library reconciliation, then queues missing or changed visual embeddings. Use it as a manual recovery/rebuild action, not as the routine refresh.
- Visual embedding work runs in small resumable batches.
- Photos are embedded directly. Videos use three sampled frames near the beginning, midpoint, and end. GIF indexing samples up to three frames using bounded offsets near the start of the animation (initial frame, about 100 ms, and about 250 ms), then averages and normalizes their embeddings. This is bounded sampling, not a scan of the entire animation; content appearing later may still be missed. If animated decoding is unavailable, My Media falls back to the first decodable frame.
- Background embedding work waits until Android reports that the battery is not low.
- Settings shows the media count, pending embeddings, completed embeddings, skipped items, last scan, and current batch progress.
- **Retry skipped items** queues files that previously could not be decoded.

The catalog only removes missing records after a complete scan with full library access. With selected-media access, unseen records are retained because Android may simply be hiding them from the app.

## Privacy and connectivity

The Android app has no `INTERNET` or `ACCESS_NETWORK_STATE` permission. Media discovery, indexing, image/text inference, and visual search run locally. My Media has no account, cloud relay, analytics, ads, telemetry, remote model download, or remote inference.

Sharing uses Android's system Sharesheet. The target app and any transfer it performs are controlled by Android and the selected target, not by My Media.

## Troubleshooting

- **Some media is missing:** check Android's photo/video permission and whether the item is included in the selected-media grant.
- **Visual search returns no items:** open Settings and check the indexed/pending counts. Tap **Index now** if work is not queued. Results cannot include files that have not been embedded.
- **Indexing is queued but not progressing:** background embedding waits while battery is low. Keep the app installed and allow Android to run background work.
- **An item is skipped:** check that Android can open the original file, then use **Retry skipped items** in Settings.
- **Move leaves two copies:** Android did not authorize deletion of the original. The destination copy is retained by design; the original was not deleted.
- **Copy reports a name collision:** rename the destination file or the source item, then retry.
- **A rename/delete prompt was declined:** no change was made. Repeat the operation and approve Android's request if you want it completed.
- **Visual results are approximate:** try a shorter description with the most distinctive objects, colors, and setting. The model is a local ranking aid, not a guarantee of object or relationship detection.

## Favorite indicators

A star appears at the top-right of each media thumbnail. A filled gold star means the item is saved as a favorite; tap it to toggle the state. The Favorites filter shows only saved items. The viewer also has a Save/Saved control. Favorite state is stored locally and does not alter the original file.
