package com.legitbydefault.mymedia

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Stable little-endian storage and similarity helpers for 512-float visual embeddings. */
object EmbeddingVectorCodec {
    fun encode(values: FloatArray): ByteArray {
        require(values.isNotEmpty()) { "An embedding cannot be empty." }
        require(values.all { it.isFinite() }) { "An embedding must contain only finite values." }
        val buffer = ByteBuffer.allocate(values.size * java.lang.Float.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        values.forEach(buffer::putFloat)
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray? {
        if (bytes.isEmpty() || bytes.size % java.lang.Float.BYTES != 0) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val values = FloatArray(bytes.size / java.lang.Float.BYTES) { buffer.float }
        return values.takeIf { it.all(Float::isFinite) }
    }

    fun normalize(values: FloatArray): FloatArray {
        require(values.isNotEmpty()) { "An embedding cannot be empty." }
        require(values.all { it.isFinite() }) { "An embedding must contain only finite values." }
        val normSquared = values.sumOf { it.toDouble() * it.toDouble() }
        require(normSquared > 1e-12) { "A zero-length embedding cannot be normalized." }
        val inverseNorm = (1.0 / sqrt(normSquared)).toFloat()
        return FloatArray(values.size) { values[it] * inverseNorm }
    }

    fun cosineSimilarity(left: FloatArray, right: FloatArray): Float {
        if (left.isEmpty() || left.size != right.size) return 0f
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        for (index in left.indices) {
            val a = left[index].toDouble()
            val b = right[index].toDouble()
            if (!a.isFinite() || !b.isFinite()) return 0f
            dot += a * b
            leftNorm += a * a
            rightNorm += b * b
        }
        if (leftNorm <= 1e-12 || rightNorm <= 1e-12) return 0f
        return (dot / (sqrt(leftNorm) * sqrt(rightNorm))).toFloat()
    }
}
