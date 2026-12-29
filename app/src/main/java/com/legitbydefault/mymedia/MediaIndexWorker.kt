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
            val scan = withContext(Dispatchers.IO) {
                MediaStoreRepository(applicationContext).scanMedia()
            }
            withContext(Dispatchers.IO) {
                val database = MediaIndexDatabase(applicationContext)
                try {
                    database.sync(scan.items, removeMissing = scan.complete && hasFullMediaAccess(applicationContext), scanStartedAt = scan.scanStartedAt)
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
}

fun hasFullMediaAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}
