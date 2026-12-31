# Media storage and file-management behavior

## Gallery and storage access

- My Media reads photos, videos, and GIFs directly from Android MediaStore. It does not import or silently duplicate the underlying media.
- Pictures displays the media list. Albums groups items using Android's bucket metadata. Folders provides nested navigation through folders that contain accessible media.
- The folder browser is limited to content exposed by MediaStore and the permissions granted by Android. It is not an unrestricted file manager; empty folders and inaccessible locations are not shown.
- Android 14+ selected-photo access is respected. The app does not remove unseen catalog records unless both image and video collections were scanned successfully with full access.

## File actions

- Share sends the original content URI through Android's Sharesheet with a temporary read grant. Available destinations depend on installed apps.
- Delete is available from the viewer, requires an in-app confirmation, and uses Android's system approval flow where required.
- Rename validates the name and checks for collisions in the relevant image or video collection. Android 11+ uses `MediaStore.createWriteRequest`; Android 10 handles `RecoverableSecurityException`.
- Settings lets the user grant persistent access to one destination folder through Android's folder picker. Copy and Move appear in the viewer when a destination is configured.
- Copy streams data in bounded memory, refuses destination-name collisions including case-only differences, then reopens the destination and verifies both byte count and SHA-256 before reporting success.
- A failed copy or verification asks the destination provider to remove the incomplete file. If the provider refuses cleanup, the app reports that explicitly; it cannot force a third-party document provider to delete a file.
- Move is copy-first. My Media requests deletion of the original only after the destination copy passes verification. If Android denies deletion or deletion fails, the original remains and the verified copy is retained.
- Destination-folder access can be removed from Settings.

## Local index

- The SQLite catalog stores media URIs and metadata; media files remain in their original locations.
- Metadata changes clear any prior embedding so future indexing can regenerate it. Unchanged rows retain their embedding fields.
- Foreground refresh and a 12-hour WorkManager job synchronize the catalog.
- Each scan records its start time. A scan that began before the last committed scan is rejected, preventing out-of-order scans from overwriting newer rows or deleting records added by a newer scan.
- Stale records are removed only after complete image and video scans with full media access.
- Settings displays catalog count, pending, indexed, and skipped embedding counts, last successful scan time, and current batch progress. On-device embeddings and Visual search are implemented; their retrieval quality and Android ONNX Runtime compatibility still require physical-device acceptance testing.

## Verification still required

Code-level tests cover filename validation, scan ordering, exact-copy SHA-256 verification, and rejection of truncated or corrupted copies. Physical testing is still required for Android 10 and Android 11+, third-party media ownership, partial permissions, SD cards and document providers, large files, duplicate names, provider failures, and delete approval/cancellation.
