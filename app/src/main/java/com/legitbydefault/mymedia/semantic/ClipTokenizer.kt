package com.legitbydefault.mymedia.semantic

import android.content.res.AssetManager
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

data class ClipTokenSequence(val inputIds: LongArray, val attentionMask: LongArray)

/** Offline CLIP byte-level BPE tokenizer for the pinned TinyCLIP model. */
class ClipTokenizer private constructor(
    vocabulary: Map<String, Long>,
    merges: List<Pair<String, String>>,
    private val contextLength: Int
) {
    private val vocabulary = vocabulary.toMap()
    private val mergeRanks = merges.withIndex().associate { it.value to it.index }
    private val bpeCache = ConcurrentHashMap<String, List<String>>()
    private val byteEncoder = createByteEncoder()

    init {
        require(contextLength >= 2)
        require(this.vocabulary[BOS_TOKEN] == BOS_ID) { "Tokenizer BOS token does not match the model." }
        require(this.vocabulary[EOS_TOKEN] == EOS_ID) { "Tokenizer EOS token does not match the model." }
    }

    fun encode(text: String): ClipTokenSequence {
        val contentIds = ArrayList<Long>()
        val matcher = TOKEN_PATTERN.matcher(normalize(text))
        while (matcher.find()) {
            val token = matcher.group()
            when (token) {
                BOS_TOKEN -> contentIds.add(BOS_ID)
                EOS_TOKEN -> contentIds.add(EOS_ID)
                else -> bpe(byteEncode(token)).forEach { contentIds.add(vocabulary[it] ?: EOS_ID) }
            }
        }

        val retained = contentIds.take(contextLength - 2)
        val inputIds = LongArray(contextLength)
        val attentionMask = LongArray(contextLength)
        inputIds[0] = BOS_ID
        retained.forEachIndexed { index, id -> inputIds[index + 1] = id }
        val eosIndex = retained.size + 1
        inputIds[eosIndex] = EOS_ID
        for (index in 0..eosIndex) attentionMask[index] = 1L
        return ClipTokenSequence(inputIds, attentionMask)
    }

    private fun normalize(value: String): String {
        val nfc = Normalizer.normalize(value, Normalizer.Form.NFC)
        return WHITESPACE_PATTERN.matcher(nfc).replaceAll(" ").trim().lowercase(Locale.ROOT)
    }

    private fun byteEncode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return buildString(bytes.size) {
            bytes.forEach { byte -> append(byteEncoder[byte.toInt() and 0xff]) }
        }
    }

    private fun bpe(encodedToken: String): List<String> {
        bpeCache[encodedToken]?.let { return it }
        val result = mergeBpe(encodedToken)
        bpeCache.putIfAbsent(encodedToken, result)
        return result
    }

    private fun mergeBpe(encodedToken: String): List<String> {
        if (encodedToken.isEmpty()) return emptyList()
        val symbols = encodedToken.map { it.toString() }.toMutableList()
        symbols[symbols.lastIndex] = symbols.last() + END_OF_WORD

        while (symbols.size > 1) {
            var selectedPair: Pair<String, String>? = null
            var selectedRank = Int.MAX_VALUE
            for (index in 0 until symbols.lastIndex) {
                val pair = symbols[index] to symbols[index + 1]
                val rank = mergeRanks[pair] ?: continue
                if (rank < selectedRank) {
                    selectedRank = rank
                    selectedPair = pair
                }
            }
            val pair = selectedPair ?: break
            val merged = ArrayList<String>(symbols.size)
            var index = 0
            while (index < symbols.size) {
                if (index < symbols.lastIndex &&
                    symbols[index] == pair.first &&
                    symbols[index + 1] == pair.second
                ) {
                    merged.add(pair.first + pair.second)
                    index += 2
                } else {
                    merged.add(symbols[index])
                    index += 1
                }
            }
            symbols.clear()
            symbols.addAll(merged)
        }
        return symbols
    }

    companion object {
        const val CONTEXT_LENGTH = 77
        const val PAD_ID = 0L
        const val BOS_ID = 49406L
        const val EOS_ID = 49407L

        private const val BOS_TOKEN = "<|startoftext|>"
        private const val EOS_TOKEN = "<|endoftext|>"
        private const val END_OF_WORD = "</w>"

        private val TOKEN_PATTERN = Pattern.compile(
            """<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\t\n\u000B\f\r \u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\p{L}\p{N}]+"""
        )
        private val WHITESPACE_PATTERN = Pattern.compile("""[\t\n\u000B\f\r \u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+""")

        fun fromAssets(assets: AssetManager, directory: String = "model/tokenizer"): ClipTokenizer {
            val vocabText = assets.open("$directory/vocab.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(vocabText)
            val vocabulary = HashMap<String, Long>(json.length())
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                vocabulary[key] = json.getLong(key)
            }
            val merges = assets.open("$directory/merges.txt")
                .bufferedReader(Charsets.UTF_8)
                .useLines { lines ->
                    lines.drop(1).mapNotNull { line ->
                        val parts = line.trim().split(' ')
                        if (parts.size == 2) parts[0] to parts[1] else null
                    }.toList()
                }
            return ClipTokenizer(vocabulary, merges, CONTEXT_LENGTH)
        }

        internal fun forTesting(
            vocabulary: Map<String, Long>,
            merges: List<Pair<String, String>>,
            contextLength: Int = CONTEXT_LENGTH
        ): ClipTokenizer = ClipTokenizer(vocabulary, merges, contextLength)

        private fun createByteEncoder(): CharArray {
            val bytes = ArrayList<Int>(256)
            bytes.addAll('!'.code..'~'.code)
            bytes.addAll('¡'.code..'¬'.code)
            bytes.addAll('®'.code..'ÿ'.code)
            val codePoints = ArrayList<Int>(256)
            codePoints.addAll(bytes)
            var extra = 0
            for (byteValue in 0..255) {
                if (byteValue !in bytes) {
                    bytes.add(byteValue)
                    codePoints.add(256 + extra)
                    extra += 1
                }
            }
            val encoder = CharArray(256)
            for (index in bytes.indices) encoder[bytes[index]] = codePoints[index].toChar()
            return encoder
        }
    }
}
