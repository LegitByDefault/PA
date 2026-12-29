package com.legitbydefault.mymedia.semantic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipTokenizerTest {
    private val tokenizer = ClipTokenizer.forTesting(
        vocabulary = mapOf(
            "<|startoftext|>" to 49406L,
            "<|endoftext|>" to 49407L,
            "a</w>" to 320L,
            "cat</w>" to 2368L,
            "dog</w>" to 1929L
        ),
        merges = listOf(
            "c" to "a",
            "ca" to "t</w>",
            "d" to "o",
            "do" to "g</w>"
        )
    )

    @Test
    fun normalizesCaseAndWhitespaceAndAddsSpecialTokens() {
        val encoded = tokenizer.encode("A   CAT")
        assertArrayEquals(longArrayOf(49406L, 320L, 2368L, 49407L, 0L), encoded.inputIds.copyOfRange(0, 5))
        assertArrayEquals(longArrayOf(1L, 1L, 1L, 1L, 0L), encoded.attentionMask.copyOfRange(0, 5))
        assertEquals(77, encoded.inputIds.size)
    }

    @Test
    fun mergesByteLevelSubwordsInRankOrder() {
        val encoded = tokenizer.encode("DOG")
        assertArrayEquals(longArrayOf(49406L, 1929L, 49407L), encoded.inputIds.copyOfRange(0, 3))
    }

    @Test
    fun truncatesContentAndKeepsEndTokenAndMaskConsistent() {
        val encoded = tokenizer.encode(List(100) { "a" }.joinToString(" "))
        assertEquals(77, encoded.inputIds.size)
        assertEquals(49406L, encoded.inputIds.first())
        assertEquals(49407L, encoded.inputIds.last())
        assertEquals(77, encoded.attentionMask.count { it == 1L })
        assertEquals(75, encoded.inputIds.count { it == 320L })
    }

    @Test
    fun emptyQueryStillContainsStartAndEndTokens() {
        val encoded = tokenizer.encode("   ")
        assertArrayEquals(longArrayOf(49406L, 49407L, 0L), encoded.inputIds.copyOfRange(0, 3))
        assertArrayEquals(longArrayOf(1L, 1L, 0L), encoded.attentionMask.copyOfRange(0, 3))
    }
}
