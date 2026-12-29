package com.legitbydefault.mymedia

/** Filters cached search results against the media URIs currently granted by Android. */
internal object MediaSearchResultPolicy {
    fun <T> onlyCurrentlyAccessible(
        results: List<T>,
        accessibleUris: Set<String>,
        uriOf: (T) -> String
    ): List<T> = results.filter { uriOf(it) in accessibleUris }
}
