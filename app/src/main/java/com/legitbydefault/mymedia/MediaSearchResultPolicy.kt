package com.legitbydefault.mymedia

/** Prevents cached search-index rows from exposing media outside current Android grants. */
internal object MediaSearchResultPolicy {
    fun onlyCurrentlyAccessible(
        results: List<MediaItem>,
        accessibleUris: Set<String>
    ): List<MediaItem> = results.filter { it.uri.toString() in accessibleUris }
}
