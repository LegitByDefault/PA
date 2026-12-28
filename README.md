# My Media

A private, offline-first Android media gallery by LegitByDefault.

## Privacy contract

- The app manifest deliberately omits the Android `INTERNET` permission.
- No accounts, analytics, ads, telemetry, cloud sync, upload, or remote inference.
- Media discovery and indexing run on-device using Android MediaStore.
- Visual recognition and semantic search will use bundled local models.
- No Google Play Services, Google ML Kit, Firebase, or Google Photos integration.

## Build-time vs runtime

Gradle downloads open-source build dependencies when compiling. Those dependencies are packaged into the APK. The installed app has no network permission and cannot make ordinary network connections. Android itself and other apps on the device remain outside this app's control.

## Current foundation

- Kotlin + Jetpack Compose.
- Local photo/video discovery through MediaStore.
- File-name search and All / Photos / Videos / GIF filters.
- Album grouping by MediaStore bucket.
- Dark charcoal interface with the MM mark.
- Android 10+ permission declarations, including Android 14 selected-media access.

## Build

Open the project in Android Studio (JDK 17, Android SDK 35), allow Gradle to resolve build-time dependencies, then run the `app` configuration. A GitHub Actions workflow also assembles a debug APK on pushes to the development branch.

## Roadmap

1. Complete permission handling and reliable thumbnail loading, including animated GIF and video previews.
2. Full-screen photo, GIF, and video viewer; sorting, selection, share, delete, favorites.
3. Persistent local index and incremental background scanning.
4. Bundled on-device visual recognition model and searchable local labels.
5. Semantic image search using a fully local model.
6. Privacy review, device testing, signed APK, and user guide.
