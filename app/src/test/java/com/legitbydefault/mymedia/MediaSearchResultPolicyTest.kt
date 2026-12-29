package com.legitbydefault.mymedia

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSearchResultPolicyTest {
    @Test
    fun visualResultsAreLimitedToCurrentlyAccessibleMediaAndKeepRankOrder() {
        val results = listOf(
            "content://media/1" to "first",
            "content://media/2" to "inaccessible",
            "content://media/3" to "third"
        )

        val visible = MediaSearchResultPolicy.onlyCurrentlyAccessible(
            results,
            setOf("content://media/1", "content://media/3")
        ) { it.first }

        assertEquals(listOf(results[0], results[2]), visible)
    }
}
