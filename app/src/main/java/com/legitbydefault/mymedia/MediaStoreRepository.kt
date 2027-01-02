package com.legitbydefault.mymedia

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore

data class MediaScanResult(
    val items: List<MediaItem>,
    val complete: Boolean,
    val scanStartedAt: Long,
    val generation: Long = 0L,
    val volumeVersion: String? = null,
    val incremental: Boolean = false
)

class MediaStoreRepository(private val context: Context) {
    fun loadMedia(): List<MediaItem> = scanMedia().items

    /** Full reconciliation for first indexing, explicit rebuilds, and recovery. */
    fun scanMedia(): MediaScanResult = scanMediaInternal(null)

    /** Query only rows added or modified since the last committed MediaStore generation. */
    fun scanMediaSince(generation: Long, expectedVersion: String?): MediaScanResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || generation <= 0L || !hasSingleExternalVolume()) return scanMedia()
        val currentVersion = currentVolumeVersion()
        if (expectedVersion.isNullOrBlank() || currentVersion == null || currentVersion != expectedVersion) return scanMedia()
        return scanMediaInternal(generation)
    }

    private fun hasSingleExternalVolume(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val volumes = MediaStore.getExternalVolumeNames(context)
            volumes.size == 1 && volumes.contains(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }.getOrDefault(false)
    } else false

    fun currentVolumeVersion(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasSingleExternalVolume()) {
        runCatching { MediaStore.getVersion(context) }.getOrNull()
    } else null

    private fun scanMediaInternal(sinceGeneration: Long?): MediaScanResult {
        val scanStartedAt = System.currentTimeMillis()
        val versionAtStart = currentVolumeVersion()
        val resolver = context.contentResolver
        val results = mutableListOf<MediaItem>()
        var complete = true
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.BUCKET_ID)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.RELATIVE_PATH)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.GENERATION_MODIFIED)
            }
        }.toTypedArray()
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )

        collections.forEach { collection ->
            val cursor = try {
                resolver.query(
                    collection,
                    projection,
                    if (sinceGeneration != null) "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?" else null,
                    sinceGeneration?.let { arrayOf(it.toString()) },
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )
            } catch (_: SecurityException) {
                complete = false
                null
            } catch (_: IllegalArgumentException) {
                // A vendor MediaStore may not expose generation columns consistently.
                complete = false
                null
            }
            if (cursor == null) {
                complete = false
                return@forEach
            }
            cursor.use {
                val idCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val dateCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val modifiedCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val sizeCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val bucketIdCol = it.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                val bucketNameCol = it.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val relativePathCol = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                while (it.moveToNext()) {
                    val id = it.getLong(idCol)
                    val mime = it.getString(mimeCol).orEmpty()
                    val isVideo = mime.startsWith("video/")
                    val kind = when {
                        mime.equals("image/gif", ignoreCase = true) -> MediaKind.GIF
                        isVideo -> MediaKind.VIDEO
                        else -> MediaKind.PHOTO
                    }
                    results += MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        name = it.getString(nameCol).orEmpty(),
                        mimeType = mime,
                        dateAdded = it.getLong(dateCol),
                        bucketId = if (bucketIdCol >= 0) it.getString(bucketIdCol) else null,
                        bucketName = if (bucketNameCol >= 0) it.getString(bucketNameCol) else null,
                        relativePath = if (relativePathCol >= 0) it.getString(relativePathCol) else null,
                        kind = kind,
                        dateModified = it.getLong(modifiedCol),
                        sizeBytes = it.getLong(sizeCol)
                    )
                }
            }
        }
        val generation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasSingleExternalVolume()) {
            runCatching { MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY) }.getOrDefault(0L)
        } else 0L
        val version = currentVolumeVersion()
        if (sinceGeneration != null && versionAtStart != version) complete = false
        return MediaScanResult(
            results.sortedByDescending { it.dateAdded },
            complete,
            scanStartedAt,
            generation,
            version,
            sinceGeneration != null
        )
    }
}
