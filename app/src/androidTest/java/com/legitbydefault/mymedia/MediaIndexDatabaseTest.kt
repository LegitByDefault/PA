package com.legitbydefault.mymedia

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaIndexDatabaseTest {
    @Test
    fun incrementalSyncKeepsUnchangedRowsAndAdvancesCheckpoint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val database = MediaIndexDatabase(context)
        val first = MediaItem(
            id = 7101L,
            uri = Uri.parse("content://media/external/images/media/7101"),
            name = "first.jpg",
            mimeType = "image/jpeg",
            dateAdded = 100L,
            bucketId = "camera",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            kind = MediaKind.PHOTO,
            dateModified = 200L,
            sizeBytes = 300L
        )
        val second = first.copy(
            id = 7102L,
            uri = Uri.parse("content://media/external/images/media/7102"),
            name = "second.jpg"
        )
        try {
            assertTrue(
                database.sync(
                    listOf(first, second),
                    removeMissing = true,
                    scanStartedAt = 10_000L,
                    checkpoint = MediaStoreCheckpoint(40L, "store-v1"),
                    fullReconciliation = true
                )
            )
            assertEquals(MediaStoreCheckpoint(40L, "store-v1"), database.mediaStoreCheckpoint())
            assertEquals(10_000L, database.lastFullReconciliationAt())
            assertTrue(
                database.sync(
                    listOf(first.copy(name = "first-renamed.jpg", dateModified = 201L)),
                    removeMissing = false,
                    scanStartedAt = 11_000L,
                    checkpoint = MediaStoreCheckpoint(55L, "store-v1")
                )
            )
            assertEquals(2, database.allMedia().size)
            assertEquals(
                setOf("first-renamed.jpg", "second.jpg"),
                database.allMedia().map { it.name }.toSet()
            )
            assertEquals(MediaStoreCheckpoint(55L, "store-v1"), database.mediaStoreCheckpoint())
            assertEquals(10_000L, database.lastFullReconciliationAt())
        } finally {
            database.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    @Test
    fun storesRanksAndInvalidatesEmbeddingsWhenMediaChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val database = MediaIndexDatabase(context)
        val uri = Uri.parse("content://media/external/images/media/7001")
        val original = MediaItem(
            id = 7001L,
            uri = uri,
            name = "red-car.jpg",
            mimeType = "image/jpeg",
            dateAdded = 100L,
            bucketId = "camera",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            kind = MediaKind.PHOTO,
            dateModified = 200L,
            sizeBytes = 300L
        )
        try {
            assertTrue(database.sync(listOf(original), removeMissing = false, scanStartedAt = 1_000L))
            assertEquals(1, database.pendingEmbeddingItems(MODEL_KEY).size)

            assertTrue(
                database.storeEmbedding(
                    uri.toString(),
                    original.dateModified,
                    original.sizeBytes,
                    MODEL_KEY,
                    floatArrayOf(1f, 0f, 0f)
                )
            )
            val hits = database.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY)
            assertEquals(1, hits.size)
            assertEquals(uri, hits.single().item.uri)
            assertEquals(1, database.stats().indexedEmbeddingCount)

            assertEquals(1, database.pendingEmbeddingItems("newer-model").size)
            assertEquals(1, database.stats().awaitingEmbeddingCount)
            assertTrue(database.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY).isEmpty())
            assertTrue(
                database.storeEmbedding(
                    uri.toString(),
                    original.dateModified,
                    original.sizeBytes,
                    MODEL_KEY,
                    floatArrayOf(1f, 0f, 0f)
                )
            )

            val changed = original.copy(name = "blue-car.jpg", dateModified = 201L, sizeBytes = 301L)
            assertTrue(database.sync(listOf(changed), removeMissing = false, scanStartedAt = 2_000L))
            assertTrue(database.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY).isEmpty())
            assertEquals(1, database.pendingEmbeddingItems(MODEL_KEY).size)

            assertTrue(
                database.markEmbeddingFailed(
                    uri.toString(),
                    changed.dateModified,
                    changed.sizeBytes,
                    MODEL_KEY
                )
            )
            assertEquals(1, database.stats().failedEmbeddingCount)
            assertTrue(database.pendingEmbeddingItems(MODEL_KEY).isEmpty())
            assertEquals(1, database.retryFailedEmbeddings())
            assertEquals(0, database.stats().failedEmbeddingCount)
            assertEquals(1, database.pendingEmbeddingItems(MODEL_KEY).size)

            assertFalse(database.sync(listOf(original), removeMissing = false, scanStartedAt = 1_500L))
        } finally {
            database.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    @Test
    fun pendingEmbeddingsSurviveDatabaseReopenAndResumeAfterInterruption() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val completed = MediaItem(
            id = 7010L,
            uri = Uri.parse("content://media/external/images/media/7010"),
            name = "completed.jpg",
            mimeType = "image/jpeg",
            dateAdded = 100L,
            bucketId = null,
            bucketName = null,
            relativePath = null,
            kind = MediaKind.PHOTO,
            dateModified = 200L,
            sizeBytes = 300L
        )
        val interrupted = completed.copy(
            id = 7011L,
            uri = Uri.parse("content://media/external/images/media/7011"),
            name = "pending.jpg"
        )

        val beforeInterruption = MediaIndexDatabase(context)
        try {
            assertTrue(
                beforeInterruption.sync(
                    listOf(completed, interrupted),
                    removeMissing = false,
                    scanStartedAt = 4_000L
                )
            )
            // Simulate a worker stopping after one item in its batch.
            assertTrue(
                beforeInterruption.storeEmbedding(
                    completed.uri.toString(),
                    completed.dateModified,
                    completed.sizeBytes,
                    MODEL_KEY,
                    floatArrayOf(1f, 0f, 0f)
                )
            )
        } finally {
            beforeInterruption.close()
        }

        val afterRestart = MediaIndexDatabase(context)
        try {
            val stats = afterRestart.stats()
            assertEquals(2, stats.mediaCount)
            assertEquals(1, stats.indexedEmbeddingCount)
            assertEquals(1, stats.awaitingEmbeddingCount)
            assertEquals(
                completed.uri,
                afterRestart.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY).single().item.uri
            )
            assertEquals(
                interrupted.uri,
                afterRestart.pendingEmbeddingItems(MODEL_KEY).single().uri
            )
            assertTrue(
                afterRestart.storeEmbedding(
                    interrupted.uri.toString(),
                    interrupted.dateModified,
                    interrupted.sizeBytes,
                    MODEL_KEY,
                    floatArrayOf(0f, 1f, 0f)
                )
            )
        } finally {
            afterRestart.close()
        }

        val afterResume = MediaIndexDatabase(context)
        try {
            val stats = afterResume.stats()
            assertEquals(2, stats.mediaCount)
            assertEquals(2, stats.indexedEmbeddingCount)
            assertEquals(0, stats.awaitingEmbeddingCount)
        } finally {
            afterResume.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    @Test
    fun upgradesVersionTwoDatabaseWithoutLosingExistingEmbeddings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val legacyFile = context.getDatabasePath(DATABASE_NAME)
        legacyFile.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(legacyFile, null)
        val legacyUri = "content://media/external/images/media/7020"
        val legacyVector = EmbeddingVectorCodec.encode(floatArrayOf(1f, 0f, 0f))
        try {
            legacy.execSQL(
                """
                CREATE TABLE media_index (
                    uri TEXT PRIMARY KEY NOT NULL,
                    media_id INTEGER NOT NULL,
                    display_name TEXT NOT NULL,
                    mime_type TEXT NOT NULL,
                    date_added INTEGER NOT NULL,
                    date_modified INTEGER NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    bucket_id TEXT,
                    bucket_name TEXT,
                    relative_path TEXT,
                    kind TEXT NOT NULL,
                    last_seen_generation INTEGER NOT NULL,
                    embedding BLOB,
                    embedding_model TEXT,
                    embedding_status TEXT NOT NULL DEFAULT 'pending'
                )
                """.trimIndent()
            )
            legacy.execSQL("CREATE TABLE index_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
            val row = ContentValues().apply {
                put("uri", legacyUri)
                put("media_id", 7020L)
                put("display_name", "legacy-photo.jpg")
                put("mime_type", "image/jpeg")
                put("date_added", 100L)
                put("date_modified", 200L)
                put("size_bytes", 300L)
                put("bucket_id", "camera")
                put("bucket_name", "Camera")
                put("relative_path", "DCIM/Camera/")
                put("kind", MediaKind.PHOTO.name)
                put("last_seen_generation", 400L)
                put("embedding", legacyVector)
                put("embedding_model", MODEL_KEY)
                put("embedding_status", "ready")
            }
            legacy.insertOrThrow("media_index", null, row)
            legacy.version = 2
        } finally {
            legacy.close()
        }

        val upgraded = MediaIndexDatabase(context)
        try {
            val db = upgraded.readableDatabase
            assertEquals(3, db.version)
            db.query(
                "media_index",
                arrayOf("display_name", "embedding_status", "embedding", "embedding_model"),
                "uri = ?",
                arrayOf(legacyUri),
                null,
                null,
                null
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("legacy-photo.jpg", cursor.getString(0))
                assertEquals("ready", cursor.getString(1))
                assertTrue(cursor.getBlob(2).isNotEmpty())
                assertEquals(MODEL_KEY, cursor.getString(3))
            }
            val indexes = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'media_index'",
                null
            ).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            assertTrue(indexes.contains("idx_media_index_embedding_lookup"))
            assertTrue(indexes.contains("idx_media_index_generation"))
            assertEquals(1, upgraded.stats().indexedEmbeddingCount)
        } finally {
            upgraded.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    @Test
    fun searchRanksTheClosestEmbeddingFirst() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val database = MediaIndexDatabase(context)
        val closest = MediaItem(
            id = 7002L,
            uri = Uri.parse("content://media/external/images/media/7002"),
            name = "red-car.jpg",
            mimeType = "image/jpeg",
            dateAdded = 100L,
            bucketId = null,
            bucketName = null,
            relativePath = null,
            kind = MediaKind.PHOTO,
            dateModified = 200L,
            sizeBytes = 300L
        )
        val other = closest.copy(
            id = 7003L,
            uri = Uri.parse("content://media/external/images/media/7003"),
            name = "blue-sky.jpg"
        )
        try {
            assertTrue(database.sync(listOf(closest, other), removeMissing = false, scanStartedAt = 3_000L))
            assertTrue(database.storeEmbedding(closest.uri.toString(), closest.dateModified, closest.sizeBytes, MODEL_KEY, floatArrayOf(1f, 0f, 0f)))
            assertTrue(database.storeEmbedding(other.uri.toString(), other.dateModified, other.sizeBytes, MODEL_KEY, floatArrayOf(0f, 1f, 0f)))

            val hits = database.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY)
            assertEquals(2, hits.size)
            assertEquals(closest.uri, hits.first().item.uri)
            assertTrue(hits.first().score > hits.last().score)
        } finally {
            database.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    @Test
    fun recordsLocalIndexingAndSearchLatencyForOneThousandItems() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        val database = MediaIndexDatabase(context)
        val items = (0 until 1_000).map { index ->
            MediaItem(
                id = 10_000L + index,
                uri = Uri.parse("content://media/external/images/media/${10_000L + index}"),
                name = "benchmark-$index.jpg",
                mimeType = "image/jpeg",
                dateAdded = index.toLong(),
                bucketId = "benchmark",
                bucketName = "Benchmark",
                relativePath = "DCIM/Benchmark/",
                kind = MediaKind.PHOTO,
                dateModified = 200L,
                sizeBytes = 300L
            )
        }
        try {
            val syncStarted = SystemClock.elapsedRealtimeNanos()
            assertTrue(database.sync(items, removeMissing = false, scanStartedAt = 9_000L))
            val syncMs = (SystemClock.elapsedRealtimeNanos() - syncStarted) / 1_000_000.0

            val embeddingStarted = SystemClock.elapsedRealtimeNanos()
            items.forEachIndexed { index, item ->
                val vector = if (index % 2 == 0) floatArrayOf(1f, 0f, 0f) else floatArrayOf(0f, 1f, 0f)
                assertTrue(database.storeEmbedding(item.uri.toString(), item.dateModified, item.sizeBytes, MODEL_KEY, vector))
            }
            val embeddingStoreMs = (SystemClock.elapsedRealtimeNanos() - embeddingStarted) / 1_000_000.0

            val searchStarted = SystemClock.elapsedRealtimeNanos()
            val hits = database.searchEmbeddings(floatArrayOf(1f, 0f, 0f), MODEL_KEY, limit = 100)
            val searchMs = (SystemClock.elapsedRealtimeNanos() - searchStarted) / 1_000_000.0
            assertEquals(100, hits.size)
            assertEquals(1_000, database.stats().indexedEmbeddingCount)
            Log.i(
                "MyMediaIndexPerf",
                "items=1000 metadataSyncMs=$syncMs embeddingStoreMs=$embeddingStoreMs " +
                    "embeddingStoreItemsPerSecond=${1_000_000.0 / embeddingStoreMs} top100SearchMs=$searchMs"
            )
        } finally {
            database.close()
            context.deleteDatabase(DATABASE_NAME)
        }
    }

    companion object {
        private const val DATABASE_NAME = "my_media_index.db"
        private const val MODEL_KEY = "tinyclip-test-model"
    }
}
