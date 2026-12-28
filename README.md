# My Media

A private, offline-first media library for Android and Windows 11 by Ragnarok / LegitByDefault.

## Windows 11 companion

A separate WPF desktop gallery is now present in `windows/MyMedia.Windows`. It lets the user select local folders, browse photos/GIFs/videos, filter by file type and name, keep favorites, open files, and show them in Explorer. It does not copy media when a folder is added. Pairing, Wi-Fi transfer/sync, and Bluetooth handoff are not yet implemented; see `docs/windows-companion-and-device-sync.md`.

## Privacy contract

- The current Android build explicitly removes Android `INTERNET` and `ACCESS_NETWORK_STATE` permissions, including declarations contributed by libraries. This remains true until the opt-in local-LAN connection feature is implemented and reviewed.
- CI inspects the packaged APK and fails if either network permission is present.
- No accounts, analytics, ads, telemetry, cloud relay, remote upload, or remote inference. Future Wi-Fi pairing/sync will use direct private-LAN connections only and will require an explicit opt-in; Android will then need the broad socket permission, with code-level restrictions to paired private-LAN peers.
- Media discovery reads original files through Android MediaStore; the app does not import or duplicate media into app-private storage.
- Current gallery access is permission-based across accessible media, not yet limited by a user-selected folder list. Albums group files by their existing MediaStore folder/bucket.
- The Share action hands the original file URI to Android's system Sharesheet; compatible installed targets (such as email or Bluetooth/nearby sharing) depend on the device.
- Moving/copying files and a full folder/file browser are not implemented yet; see `docs/media-folder-and-file-management.md` for the planned behavior.
- Media discovery and indexing run on-device using Android MediaStore.
- Visual recognition and semantic search will use bundled local models.
- No Google Play Services, Google ML Kit, Firebase, or Google Photos integration.

## Build-time vs runtime

Gradle downloads open-source build dependencies when compiling. Those dependencies are packaged into the APK. The installed app has no network permission and cannot make ordinary network connections. Android itself and other apps on the device remain outside this app's control.

## Current foundation

- Windows 11 WPF companion gallery foundation in `windows/MyMedia.Windows`; separate Windows CI build is enabled.

- Kotlin + Jetpack Compose.
- Local photo/video discovery through MediaStore.
- File-name search and All / Photos / Videos / GIF / Favorites filters.
- Album grouping by MediaStore bucket.
- Full-screen image viewing, system-handler playback for video/GIF, and Android share-sheet support.
- Locally stored favorites and sorting by newest, oldest, or name.
- About screen credits Developer: Ragnarok.
- Dark charcoal interface with the MM mark.
- Android 10+ permission declarations, including Android 14 selected-media access.

## Build

Windows 11: install the .NET 8 SDK and run `dotnet build windows/MyMedia.Windows/MyMedia.Windows.csproj --configuration Release`.

Android: open the project in Android Studio (JDK 17, Android SDK 35), allow Gradle to resolve build-time dependencies, then run the `app` configuration. A GitHub Actions workflow also assembles a debug APK on pushes to the development branch.

## Roadmap

1. Complete the Windows gallery and settings, then add secure LAN pairing, one-/two-way transfer and sync, and Bluetooth file handoff. See `docs/windows-companion-and-device-sync.md`.

1. Improve thumbnail loading and add in-app animated GIF/video playback.
2. Add multi-selection, delete, and richer album browsing.
3. Persistent local index and incremental background scanning.
4. Bundled on-device visual recognition model and searchable local labels.
5. Semantic image search using a fully local model.
6. Privacy review, device testing, signed APK, and user guide.
