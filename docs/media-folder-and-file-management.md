# Media storage and file-management requirements

## Current behavior (verified in source)

- The app queries Android MediaStore for external images and videos.
- It stores MediaStore content URIs and metadata in memory; it does not copy the underlying media into the app's private storage.
- The app currently scans all media exposed by the granted MediaStore permissions. It does not yet offer a folder-selection screen.
- Albums are grouped by MediaStore bucket/folder display name; this is not a general-purpose file explorer.
- The viewer's Share action uses Android `ACTION_SEND`, passes the original content URI with a read grant, and opens the system chooser. Compatible installed targets may include Bluetooth/nearby sharing, email, messaging, and file-transfer apps.
- The app currently has no move, copy, rename, or delete workflow.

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
3. Add safe copy/move operations with API-level-specific authorization and tests.
4. Improve Share UI and document system share targets.
5. Test on Android 10, 11+, and current Android, including files created by other apps, removable storage where supported, partial media permission, collisions, and failed copy/delete paths.
