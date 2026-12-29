package com.legitbydefault.mymedia

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingVectorCodecTest {
    @Test
    fun roundTripsLittleEndianFloatVectors() {
        val source = floatArrayOf(0.25f, -0.5f, 0.75f, 1.0f)
        val decoded = EmbeddingVectorCodec.decode(EmbeddingVectorCodec.encode(source))
        assertArrayEquals(source, decoded!!, 0.000001f)
    }

    @Test
    fun normalizedVectorHasUnitLength() {
        val normalized = EmbeddingVectorCodec.normalize(floatArrayOf(3f, 4f))
        assertEquals(0.6f, normalized[0], 0.00001f)
        assertEquals(0.8f, normalized[1], 0.00001f)
    }

    @Test
    fun cosineSimilarityRanksAlignedVectorsAboveOppositeVectors() {
        val query = floatArrayOf(1f, 0f, 0f)
        assertEquals(1f, EmbeddingVectorCodec.cosineSimilarity(query, floatArrayOf(2f, 0f, 0f)), 0.00001f)
        assertEquals(-1f, EmbeddingVectorCodec.cosineSimilarity(query, floatArrayOf(-1f, 0f, 0f)), 0.00001f)
        assertTrue(EmbeddingVectorCodec.cosineSimilarity(query, floatArrayOf(0f, 1f, 0f)) < 0.00001f)
    }

    @Test
    fun malformedEmbeddingBlobIsRejected() {
        assertNull(EmbeddingVectorCodec.decode(byteArrayOf(1, 2, 3)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroVectorCannotBeNormalized() {
        EmbeddingVectorCodec.normalize(floatArrayOf(0f, 0f))
    }
}
