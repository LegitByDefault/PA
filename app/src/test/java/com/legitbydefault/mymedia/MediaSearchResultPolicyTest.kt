package com.legitbydefault.mymedia

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSearchResultPolicyTest {
    @Test
    fun visualResultsAreLimitedToCurrentlyAccessibleMediaAndKeepRankOrder() {
        val first = item("content://media/1")
        val inaccessible = item("content://media/2")
        val third = item("content://media/3")

        val visible = MediaSearchResultPolicy.onlyCurrentlyAccessible(
            listOf(first, inaccessible, third),
            setOf(first.uri.toString(), third.uri.toString())
        )

        assertEquals(listOf(first, third), visible)
    }

    private fun item(uri: String) = MediaItem(
        id = uri.substringAfterLast('/').toLong(),
        uri = Uri.parse(uri),
        name = "item.jpg",
        mimeType = "image/jpeg",
        dateAdded = 1L,
        bucketId = null,
        bucketName = null,
        relativePath = null,
        kind = MediaKind.PHOTO,
        dateModified = 1L,
        sizeBytes = 100L
    )
}
