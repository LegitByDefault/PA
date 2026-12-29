# Media storage and file-management requirements

## Current behavior (verified in source)

- The app queries Android MediaStore for external images and videos.
- It stores MediaStore content URIs and metadata in memory; it does not copy the underlying media into the app's private storage.
- The app currently scans all media exposed by the granted MediaStore permissions. It does not yet offer a folder-selection screen.
- Albums are grouped by MediaStore bucket/folder display name; this is not a general-purpose file explorer.
- The viewer's Share action uses Android `ACTION_SEND`, passes the original content URI with a read grant, and opens the system chooser. Compatible installed targets may include Bluetooth/nearby sharing, email, messaging, and file-transfer apps.
- The item viewer now offers single-item Delete with an in-app confirmation and Android's system approval flow. API 30+ uses `MediaStore.createDeleteRequest`; API 29 handles `RecoverableSecurityException` and its user action. Copy, move, and rename are not implemented yet.

## Product direction

My Media should remain a gallery that works directly with the user's existing phone storage, not an importer that silently duplicates media into app-private storage.

Add these capabilities:

1. **Folder scope controls**
   - Let the user choose one or more folders to include in the gallery, with a clear option to include all accessible media.
   - Explain Android scoped-storage and partial-photo-access behavior. Do not imply the app can see folders Android has not granted.
   - Persist only folder tree grants and local preferences; do not copy folder contents into app storage.
   - Support rescanning and explicit removal of a folder from the gallery without deleting its files.

2. **Folder browser**
   - Provide a real folder-navigation view alongside Pictures and Albums.
   - Use Storage Access Framework folder/document URIs and Android's permitted MediaStore access; never claim to be a full unrestricted root file explorer.
   - Show each file's actual parent folder and allow opening a folder to browse its contents.

3. **File operations**
   - Add Move and Copy actions with a destination-folder picker.
   - Copy should create a new file in the destination; move should copy/verify first, then request permission to delete the original. Never delete the source if the destination write or verification fails.
   - On Android versions requiring user consent for modifying/deleting media owned by other apps, use the official user-confirmation flows (for example MediaStore createWriteRequest/createDeleteRequest where applicable). Handle recoverable security exceptions and API 29 differences.
   - Ask for confirmation before destructive operations. Do not perform silent bulk moves or deletes.
   - Preserve MIME type, display name, and sensible metadata; handle filename collisions without overwriting silently.
   - Refresh the MediaStore index after a successful operation. Keep Favorites stable if the media URI changes, preferably by a stable content identity where available.

4. **Send / Share**
   - Keep Android Sharesheet integration using the original content URI and temporary read grant.
   - Label the action clearly as Share / Send.
   - Do not build custom Bluetooth or email transports; let installed Android share targets handle delivery. Explain that target availability depends on installed apps and Android's share UI.

## Privacy and storage guarantees

- Viewing, indexing, searching, and previewing should operate on original local files.
- Model embeddings, metadata index, favorites, and preferences may live in app-private storage; the media files themselves must not be silently duplicated there.
- A copy operation intentionally creates a second user-requested copy. A move intentionally transfers the file after a safe copy and successful source-delete authorization.
- No cloud upload, network transfer by My Media itself, or runtime network permission.
- The user remains in control of folder grants and every destructive action.

## Implementation order

1. Keep existing direct MediaStore gallery behavior and add a folder-selection entry point.
2. Add folder browsing using SAF.
3. Extend file management with destination-folder selection, safe copy, verified move, collision handling, and rename. Delete is implemented as a single-item, user-approved action; add regression tests for API 29 and API 30+ flows.
4. Improve Share UI and document system share targets.
5. Test on Android 10, 11+, and current Android, including files created by other apps, removable storage where supported, partial media permission, collisions, and failed copy/delete paths.


## Implemented deletion flow (current branch)

- Delete is offered from the full-screen item viewer, not from a grid gesture.
- My Media asks for confirmation before requesting deletion.
- Android 11+ uses `MediaStore.createDeleteRequest` so the system mediates deletion approval.
- Android 10 attempts the scoped-storage delete and catches `RecoverableSecurityException` to launch the supplied user-action intent.
- A successful system approval closes the viewer and refreshes the MediaStore listing. A denied/cancelled approval leaves the media in place.
- This is a code-level implementation only; device testing across API 29, API 30+, and media owned by other apps remains required.


## Copy and move implementation (current branch)

- Settings can grant persistent access to one SAF destination folder using Android's folder picker.
- The viewer exposes Copy and Move when a destination is configured.
- Copy streams the original content URI into a new SAF document; it does not load the entire file into memory.
- Destination-name collisions are rejected. The helper never deletes or overwrites an existing destination.
- A failed or interrupted copy deletes the partial destination document.
- Move is deliberately copy-first: only after the copy completes does My Media request deletion of the original. On Android 11+, Android's system approval screen authorizes deletion. If approval is denied or cancelled, the destination copy remains and the original is retained.
- Folder grants are persisted across restarts and can be revoked from Settings.
- These operations need physical testing with internal storage, SD cards/providers, large videos, duplicate names, provider failures, and deletion approval/cancellation.


## Rename implementation (current branch)

- The item viewer provides Rename for MediaStore-backed photos, videos, and GIFs.
- Android 11+ uses `MediaStore.createWriteRequest` and waits for the system approval result before changing the display name.
- Android 10 attempts the scoped-storage metadata update and handles `RecoverableSecurityException` through Android's user-action flow.
- Names are validated against blank values, traversal tokens, path separators, and null characters. The media URI remains stable, so existing favorites remain associated with the item.
- Unit tests cover accepted names and invalid/path-traversal names. Android-version behavior and provider-specific rename behavior still require device testing.
