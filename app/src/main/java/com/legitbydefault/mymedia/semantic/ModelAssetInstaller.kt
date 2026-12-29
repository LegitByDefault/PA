package com.legitbydefault.mymedia.semantic

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

data class InstalledModelFiles(
    val imageModel: File,
    val textModel: File,
    val modelId: String,
    val revision: String,
    val imageSha256: String,
    val textSha256: String
) {
    val modelKey: String
        get() = "$modelId@$revision:$imageSha256:$textSha256"
}

/** Extracts the bundled ONNX files into app-private storage and verifies pinned SHA-256 hashes. */
object ModelAssetInstaller {
    private val lock = Any()
    @Volatile private var cachedFiles: InstalledModelFiles? = null
    private const val ASSET_ROOT = "model"
    private const val INSTALL_DIRECTORY = "tinyclip-39m-int4-v1"

    fun modelKey(context: Context): String {
        val manifestText = context.applicationContext.assets
            .open("$ASSET_ROOT/MODEL-MANIFEST.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val manifest = JSONObject(manifestText)
        val hashes = readExpectedHashes(context)
        return "${manifest.getString("model_id")}@${manifest.getString("revision")}:${hashes.getValue("tinyclip_image.onnx")}:${hashes.getValue("tinyclip_text.onnx")}"
    }

    fun ensureInstalled(context: Context): InstalledModelFiles = synchronized(lock) {
        val assets = context.applicationContext.assets
        val manifestText = assets.open("$ASSET_ROOT/MODEL-MANIFEST.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val manifest = JSONObject(manifestText)
        val modelId = manifest.getString("model_id")
        val revision = manifest.getString("revision")
        val expectedImageBytes = manifest.getLong("image_tower_bytes")
        val expectedTextBytes = manifest.getLong("text_tower_bytes")
        val expectedHashes = readExpectedHashes(context)

        val parent = File(context.noBackupFilesDir, "models")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create private model directory.")
        }
        val installDir = File(parent, INSTALL_DIRECTORY)
        val imageFile = File(installDir, "tinyclip_image.onnx")
        val textFile = File(installDir, "tinyclip_text.onnx")
        val marker = File(installDir, ".complete")
        val imageHash = expectedHashes.getValue("tinyclip_image.onnx")
        val textHash = expectedHashes.getValue("tinyclip_text.onnx")
        val expectedMarker = revision + "\n" + imageHash + "\n" + textHash + "\n"

        cachedFiles?.let { cached ->
            if (
                cached.modelId == modelId &&
                cached.revision == revision &&
                cached.imageSha256 == imageHash &&
                cached.textSha256 == textHash &&
                cached.imageModel.isFile &&
                cached.imageModel.length() == expectedImageBytes &&
                cached.textModel.isFile &&
                cached.textModel.length() == expectedTextBytes
            ) return cached
        }

        if (
            marker.isFile &&
            marker.readText() == expectedMarker &&
            ModelAssetIntegrity.matches(imageFile, expectedImageBytes, imageHash) &&
            ModelAssetIntegrity.matches(textFile, expectedTextBytes, textHash)
        ) {
            return InstalledModelFiles(imageFile, textFile, modelId, revision, imageHash, textHash).also {
                cachedFiles = it
            }
        }

        val temporaryDir = File(parent, INSTALL_DIRECTORY + ".tmp")
        temporaryDir.deleteRecursively()
        if (!temporaryDir.mkdirs()) throw IOException("Could not prepare model extraction directory.")

        try {
            val temporaryImage = File(temporaryDir, "tinyclip_image.onnx")
            val temporaryText = File(temporaryDir, "tinyclip_text.onnx")
            copyAndVerify(
                context, ASSET_ROOT + "/tinyclip_image.onnx", temporaryImage,
                imageHash, expectedImageBytes
            )
            copyAndVerify(
                context, ASSET_ROOT + "/tinyclip_text.onnx", temporaryText,
                textHash, expectedTextBytes
            )
            File(temporaryDir, ".complete").writeText(expectedMarker)

            installDir.deleteRecursively()
            if (!temporaryDir.renameTo(installDir)) {
                throw IOException("Could not finalize the offline model files.")
            }
        } catch (error: Exception) {
            temporaryDir.deleteRecursively()
            throw error
        }

        InstalledModelFiles(imageFile, textFile, modelId, revision, imageHash, textHash).also {
            cachedFiles = it
        }
    }

    private fun readExpectedHashes(context: Context): Map<String, String> {
        val text = context.assets.open(ASSET_ROOT + "/SHA256SUMS.txt")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        return text.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) null else parts[1].removePrefix("./") to parts[0]
        }.toMap()
    }

    private fun copyAndVerify(
        context: Context,
        assetPath: String,
        destination: File,
        expectedSha256: String,
        expectedBytes: Long
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
                output.fd.sync()
            }
        }
        if (destination.length() != expectedBytes) {
            destination.delete()
            throw IOException("Bundled model size check failed for " + destination.name)
        }
        val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
            destination.delete()
            throw IOException("Bundled model SHA-256 check failed for " + destination.name)
        }
    }
}
