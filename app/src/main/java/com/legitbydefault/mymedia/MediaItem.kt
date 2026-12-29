package com.legitbydefault.mymedia

import android.net.Uri

enum class MediaKind { PHOTO, VIDEO, GIF }

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val dateAdded: Long,
    val bucketId: String?,
    val bucketName: String?,
    val relativePath: String?,
    val kind: MediaKind,
    val dateModified: Long = 0L,
    val sizeBytes: Long = 0L
)
