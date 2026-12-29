package com.legitbydefault.mymedia.semantic

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipTokenizerParityTest {
    @Test
    fun matchesPinnedHuggingFaceTokenizerFixtures() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtureText = context.assets.open("model/tokenizer-fixtures.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val fixture = JSONObject(fixtureText)
        val tokenizer = ClipTokenizer.fromAssets(context.assets)
        val texts = fixture.getJSONArray("texts")
        val expectedIds = fixture.getJSONArray("input_ids")
        val expectedMasks = fixture.getJSONArray("attention_mask")
        assertEquals(77, fixture.getInt("context_length"))
        assertEquals(0L, fixture.getLong("padding_id"))

        for (row in 0 until texts.length()) {
            val actual = tokenizer.encode(texts.getString(row))
            val idsRow = expectedIds.getJSONArray(row)
            val maskRow = expectedMasks.getJSONArray(row)
            val ids = LongArray(77) { idsRow.getLong(it) }
            val mask = LongArray(77) { maskRow.getLong(it) }
            assertArrayEquals("Token IDs differ for fixture row $row", ids, actual.inputIds)
            assertArrayEquals("Attention mask differs for fixture row $row", mask, actual.attentionMask)
        }
    }
}
