package com.legitbydefault.mymedia

import org.junit.Assert.assertEquals
import org.junit.Test

class SafMediaOperationsTest {
    @Test
    fun acceptsOrdinaryMediaNames() {
        SafMediaOperations.requireValidDisplayName("family photo 01.jpg")
        SafMediaOperations.requireValidDisplayName("clip-2026_12_29.mp4")
    }

    @Test
    fun rejectsBlankAndTraversalNames() {
        listOf("", " ", ".", "..").forEach { name ->
            val error = runCatching { SafMediaOperations.requireValidDisplayName(name) }.exceptionOrNull()
            assertEquals(IllegalArgumentException::class.java, error?.javaClass)
        }
    }

    @Test
    fun rejectsPathSeparatorsAndNullCharacters() {
        listOf("../outside.jpg", "folder/photo.jpg", "folder\\photo.jpg", "bad\u0000name.jpg").forEach { name ->
            val error = runCatching { SafMediaOperations.requireValidDisplayName(name) }.exceptionOrNull()
            assertEquals(IllegalArgumentException::class.java, error?.javaClass)
        }
    }
}
