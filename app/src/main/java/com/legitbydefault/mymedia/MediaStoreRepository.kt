package com.legitbydefault.mymedia

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

class MediaStoreRepository(private val context: Context) {
    fun loadMedia(): List<MediaItem> {
        val resolver = context.contentResolver
        val results = mutableListOf<MediaItem>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )

        collections.forEach { collection ->
            // Android 14+ may grant only selected photos/videos. A denied collection
            // must not prevent the other accessible collection from being displayed.
            try {
                resolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    val bucketIdCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                    val bucketNameCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    val relativePathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val mime = cursor.getString(mimeCol).orEmpty()
                        val isVideo = mime.startsWith("video/")
                        val kind = when {
                            mime.equals("image/gif", ignoreCase = true) -> MediaKind.GIF
                            isVideo -> MediaKind.VIDEO
                            else -> MediaKind.PHOTO
                        }
                        results += MediaItem(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            name = cursor.getString(nameCol).orEmpty(),
                            mimeType = mime,
                            dateAdded = cursor.getLong(dateCol),
                            bucketId = if (bucketIdCol >= 0) cursor.getString(bucketIdCol) else null,
                            bucketName = if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null,
                            relativePath = if (relativePathCol >= 0) cursor.getString(relativePathCol) else null,
                            kind = kind
                        )
                    }
                }
            } catch (_: SecurityException) {
                // Keep results from the other collection when this one is not granted.
            }
        }
        return results.sortedByDescending { it.dateAdded }
    }
}
