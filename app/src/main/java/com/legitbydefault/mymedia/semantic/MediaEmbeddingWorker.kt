package com.legitbydefault.mymedia.semantic

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.legitbydefault.mymedia.MediaIndexDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resumable, battery-aware local embedding worker. No network access is used. */
class MediaEmbeddingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!hasAnyMediaAccess(applicationContext)) return Result.success()
        val database = MediaIndexDatabase(applicationContext)
        try {
            val modelKey = ModelAssetInstaller.modelKey(applicationContext)
            val pending = withContext(Dispatchers.IO) {
                database.pendingEmbeddingItems(modelKey, BATCH_SIZE)
            }
            if (pending.isEmpty()) return Result.success()

            val encoder = TinyClipEncoderProvider.get(applicationContext)
            if (encoder.modelKey != modelKey) return Result.retry()

            var processed = 0
            for (item in pending) {
                if (isStopped) return Result.retry()
                val embedding = withContext(Dispatchers.IO) {
                    try {
                        MediaFrameEmbedding.encode(applicationContext, encoder, item)
                    } catch (error: SecurityException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
                withContext(Dispatchers.IO) {
                    if (embedding != null) {
                        database.storeEmbedding(
                            item.uri.toString(),
                            item.dateModified,
                            item.sizeBytes,
                            encoder.modelKey,
                            embedding
                        )
                    } else {
                        database.markEmbeddingFailed(
                            item.uri.toString(),
                            item.dateModified,
                            item.sizeBytes,
                            encoder.modelKey
                        )
                    }
                }
                processed += 1
                setProgress(workDataOf("processed" to processed, "batch_size" to pending.size))
            }

            val hasMore = withContext(Dispatchers.IO) {
                database.pendingEmbeddingItems(encoder.modelKey, 1).isNotEmpty()
            }
            if (hasMore) enqueueContinuation(applicationContext)
            return Result.success()
        } catch (_: SecurityException) {
            return Result.success()
        } catch (_: Exception) {
            return Result.retry()
        } finally {
            database.close()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "my-media-visual-embedding-index"
        private const val BATCH_SIZE = 24

        fun enqueue(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request()
            )
        }

        private fun enqueueContinuation(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request()
            )
        }

        private fun request() = OneTimeWorkRequestBuilder<MediaEmbeddingWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()

        private fun hasAnyMediaAccess(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= 33) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                    (Build.VERSION.SDK_INT >= 34 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        }
    }
}
