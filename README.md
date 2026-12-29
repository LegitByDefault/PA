# My Media

A private, offline-first media library for Android and Windows 11 by Ragnarok / LegitByDefault.

## Android

The Android app is the active development priority. It currently includes:

- MediaStore photo and video discovery without importing or duplicating the original media.
- All / Photos / Videos / GIF / Favorites filters, album grouping, folder browsing, filename search, and sorting.
- Full-screen image viewing, video playback, animated GIF viewing, and Android's system Sharesheet.
- Locally stored favorites.
- Rename, delete, copy, and move actions. Copy/move use Android's Storage Access Framework destination picker. Move copies first and deletes the source only after Android authorizes deletion; if authorization is declined, the original remains.
- A persistent SQLite media catalog with incremental metadata updates and stale-scan protection.
- Battery-aware, resumable on-device visual indexing for photos, representative video frames, and sampled GIF frames.
- Filename and natural-language Visual search. Visual results are ranked locally against indexed media; existing type and Favorites filters still apply.
- Settings for destination-folder access, index status, manual indexing, and retrying skipped items.
- A detailed in-app Help section.

See [the Android user guide](docs/android-user-guide.md) for setup, search, file operations, indexing, and troubleshooting. Release signing instructions are in [docs/release-signing.md](docs/release-signing.md).

The visual model and tokenizer are bundled with the app. Model inference, media indexing, and visual search run on-device. The first search or indexing batch may take longer while the model is loaded.

## Windows 11 companion

A separate WPF desktop gallery exists in `windows/MyMedia.Windows`. Its current foundation supports local folder roots, recursive photo/GIF/video scanning, filename/folder search, filters, favorites, rescanning, opening files, showing them in Explorer, copying paths, and folder settings.

The Windows build and pairing/sync work are intentionally paused until Android reaches release readiness. Wi-Fi pairing, transfer/sync, and Bluetooth handoff are not implemented yet; see `docs/windows-companion-and-device-sync.md`.

## Privacy contract

- The Android APK removes `INTERNET` and `ACCESS_NETWORK_STATE` permissions, including declarations contributed by libraries. CI inspects the packaged APK and fails if either permission is present.
- No accounts, analytics, ads, telemetry, cloud relay, remote upload, or remote inference.
- Media discovery reads original files through Android MediaStore. The app does not import or duplicate the user's media into app-private storage.
- Gallery access is permission-based across media Android makes available to the app. Android 14 selected-media access is supported; unseen records are not purged when access is partial.
- Copy/move destinations are selected through Android's folder picker and persistent SAF access. Original media is retained unless Android approves a requested delete.
- Sharing hands the original file URI to Android's system Sharesheet. Compatible targets depend on the device.
- Future Wi-Fi pairing/sync will be direct private-LAN connections, explicitly opted into and restricted to paired peers. Network permissions will not be added until that feature is implemented and reviewed.
- No Google Play Services, Google ML Kit, Firebase, or Google Photos integration.

## Current foundation

- Kotlin, Jetpack Compose, JDK 17, Android SDK 35.
- Local photo/video discovery and incremental metadata indexing.
- Full-screen image viewer, Media3 video playback, and animated GIF playback.
- Persistent local visual embeddings with a bundled TinyCLIP image/text encoder.
- WorkManager background scanning and resumable embedding batches.
- Android 10+ media permissions, including Android 14 selected-media access.
- Dark charcoal interface with the MM mark.
- About screen credits Developer: Ragnarok.

## Build

### Android

Open the project in Android Studio with JDK 17 and Android SDK 35.

The model weights are distributed as a build artifact rather than committed to Git. For a local build, download the latest successful `mymedia-tinyclip-39m-int4-bundle` artifact from the `Publish offline model bundle` GitHub Actions workflow, extract `mymedia-tinyclip-39m-int4.zip`, and place its contents in `app/src/main/assets/model/`. The Android GitHub Actions workflow performs this automatically for development-branch and main builds.

A successful debug build is not a release APK. Release signing, ARM64 device verification, and the user guide remain release gates.

### Windows 11

Install the .NET 8 SDK and run:

```powershell
dotnet build windows/MyMedia.Windows/MyMedia.Windows.csproj --configuration Release
```

## Remaining work

1. Complete Android emulator and ARM64 phone verification, including visual-search quality, indexing performance, GIF/video handling, and file operations.
2. Complete release signing, final privacy/reliability review, and the Android user guide.
3. Resume and finish the Windows companion, enable its CI build, and test it.
4. Implement secure local Wi-Fi pairing, transfer/sync, and optional Bluetooth handoff.
