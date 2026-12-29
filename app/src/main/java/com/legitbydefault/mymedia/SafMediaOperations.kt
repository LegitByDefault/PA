package com.legitbydefault.mymedia

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.IOException

object SafMediaOperations {
    fun copyToTree(
        context: Context,
        sourceUri: Uri,
        displayName: String,
        mimeType: String,
        treeUri: Uri
    ): Uri {
        MediaNamePolicy.requireValidDisplayName(displayName)
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IOException("The selected destination folder is unavailable.")
        if (!root.canWrite()) throw IOException("Android did not grant write access to the destination folder.")
        if (root.listFiles().any { it.name?.equals(displayName, ignoreCase = true) == true }) {
            throw IOException("A file named \"$displayName\" already exists in the destination folder.")
        }
        val destination = root.createFile(mimeType.ifBlank { "application/octet-stream" }, displayName)
            ?: throw IOException("The destination provider could not create the file.")
        try {
            if (destination.name != displayName) {
                throw IOException("The destination provider changed the requested file name.")
            }
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("The original file could not be opened.")
            val fingerprint = input.use { source ->
                val output = context.contentResolver.openOutputStream(destination.uri, "w")
                    ?: throw IOException("The destination file could not be opened for writing.")
                output.use { target -> MediaStreamVerifier.copyAndFingerprint(source, target) }
            }
            val verificationInput = context.contentResolver.openInputStream(destination.uri)
                ?: throw IOException("The destination provider could not reopen the copied file for verification.")
            verificationInput.use { copied ->
                MediaStreamVerifier.verify(copied, fingerprint)
            }
            return destination.uri
        } catch (error: Exception) {
            val removed = runCatching { destination.delete() }.getOrDefault(false)
            if (!removed) {
                throw IOException(
                    "The copy failed and Android's destination provider would not remove the incomplete file.",
                    error
                )
            }
            throw error
        }
    }

}
