package com.legitbydefault.mymedia.semantic

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelAssetIntegrityTest {
    @Test
    fun validatesLengthAndSha256AndDetectsSameLengthCorruption() {
        val file = File.createTempFile("mymedia-model", ".bin")
        try {
            val original = ByteArray(4096) { (it % 251).toByte() }
            file.writeBytes(original)
            val hash = MessageDigest.getInstance("SHA-256").digest(original)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }

            assertTrue(ModelAssetIntegrity.matches(file, original.size.toLong(), hash))
            assertFalse(ModelAssetIntegrity.matches(file, original.size.toLong() + 1, hash))

            val corrupted = original.copyOf()
            corrupted[0] = (corrupted[0].toInt() xor 0x7f).toByte()
            file.writeBytes(corrupted)
            assertFalse(ModelAssetIntegrity.matches(file, original.size.toLong(), hash))
        } finally {
            file.delete()
        }
    }
}
