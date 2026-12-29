package com.legitbydefault.mymedia

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal data class CopyFingerprint(
    val byteCount: Long,
    val sha256: ByteArray
)

internal object MediaStreamVerifier {
    private const val BUFFER_SIZE = 128 * 1024

    fun copyAndFingerprint(source: InputStream, destination: OutputStream): CopyFingerprint {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            destination.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            total += count.toLong()
        }
        destination.flush()
        return CopyFingerprint(total, digest.digest())
    }

    fun verify(input: InputStream, expected: CopyFingerprint) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            digest.update(buffer, 0, count)
            total += count.toLong()
        }
        if (total != expected.byteCount || !MessageDigest.isEqual(digest.digest(), expected.sha256)) {
            throw IOException("The copied file did not pass byte-for-byte verification.")
        }
    }
}
