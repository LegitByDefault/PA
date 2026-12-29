package com.legitbydefault.mymedia

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

data class MediaScanResult(
    val items: List<MediaItem>,
    val complete: Boolean,
    val scanStartedAt: Long
)

class MediaStoreRepository(private val context: Context) {
    fun loadMedia(): List<MediaItem> = scanMedia().items

    fun scanMedia(): MediaScanResult {
        val scanStartedAt = System.currentTimeMillis()
        val resolver = context.contentResolver
        val results = mutableListOf<MediaItem>()
        var complete = true
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )

        collections.forEach { collection ->
            val cursor = try {
                resolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )
            } catch (_: SecurityException) {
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
        return MediaScanResult(results.sortedByDescending { it.dateAdded }, complete, scanStartedAt)
    }
}
