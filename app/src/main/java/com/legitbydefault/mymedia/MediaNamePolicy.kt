package com.legitbydefault.mymedia

internal object MediaNamePolicy {
    fun requireValidDisplayName(name: String) {
        require(name.isNotBlank()) { "A file name is required." }
        require(name != "." && name != "..") { "That file name is not allowed." }
        require(name.none { it == '/' || it == '\\' || it == '\u0000' }) {
            "A file name cannot contain path separators or null characters."
        }
    }
}
