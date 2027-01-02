package com.legitbydefault.mymedia

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.legitbydefault.mymedia.semantic.MediaEmbeddingWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val hasAccess = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                (Build.VERSION.SDK_INT >= 34 &&
                    ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
        } else {
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        if (!hasAccess) return Result.success()

        return try {
            withContext(Dispatchers.IO) {
                val repository = MediaStoreRepository(applicationContext)
                val fullAccess = hasFullMediaAccess(applicationContext)
                val database = MediaIndexDatabase(applicationContext)
                try {
                    val checkpoint = if (fullAccess) database.mediaStoreCheckpoint() else null
                    val lastFullScan = database.lastFullReconciliationAt()
                    val fullScanDue = fullAccess && (
                        checkpoint == null ||
                            lastFullScan <= 0L ||
                            System.currentTimeMillis() - lastFullScan >= FULL_RECONCILIATION_INTERVAL_MS
                        )
                    val scan = if (!fullScanDue && checkpoint != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        repository.scanMediaSince(checkpoint.generation, checkpoint.volumeVersion)
                    } else {
                        repository.scanMedia()
                    }
                    database.sync(
                        scan.items,
                        removeMissing = scan.complete && fullAccess && !scan.incremental,
                        scanStartedAt = scan.scanStartedAt,
                        checkpoint = if (scan.complete && fullAccess && scan.generation > 0L) {
                            MediaStoreCheckpoint(scan.generation, scan.volumeVersion)
                        } else null,
                        fullReconciliation = scan.complete && fullAccess && !scan.incremental
                    )
                } finally {
                    database.close()
                }
            }
            MediaEmbeddingWorker.enqueue(applicationContext)
            Result.success()
        } catch (_: SecurityException) {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val FULL_RECONCILIATION_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    }
}

fun hasFullMediaAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}
