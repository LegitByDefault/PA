package com.legitbydefault.mymedia

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri

data class MediaIndexStats(
    val mediaCount: Int,
    val awaitingEmbeddingCount: Int,
    val lastScanAt: Long,
    val indexedEmbeddingCount: Int = 0,
    val failedEmbeddingCount: Int = 0
)

data class MediaIndexHit(val item: MediaItem, val score: Float)

data class MediaStoreCheckpoint(val generation: Long, val volumeVersion: String?)

class MediaIndexDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "my_media_index.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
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
        db.execSQL("CREATE TABLE index_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_media_index_embedding_lookup ON media_index(embedding_status, embedding_model, date_added DESC)")
        db.execSQL("CREATE INDEX idx_media_index_generation ON media_index(last_seen_generation)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE media_index ADD COLUMN embedding_status TEXT NOT NULL DEFAULT 'pending'")
            db.execSQL(
                """
                UPDATE media_index
                SET embedding_status = CASE
                    WHEN embedding IS NOT NULL AND length(embedding) > 0 AND embedding_model IS NOT NULL THEN 'ready'
                    ELSE 'pending'
                END
                """.trimIndent()
            )
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_index_embedding_lookup ON media_index(embedding_status, embedding_model, date_added DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_index_generation ON media_index(last_seen_generation)")
        }
    }

    fun sync(
        items: List<MediaItem>,
        removeMissing: Boolean,
        scanStartedAt: Long,
        checkpoint: MediaStoreCheckpoint? = null,
        fullReconciliation: Boolean = false
    ): Boolean {
        val db = writableDatabase
        val generation = scanStartedAt
        db.beginTransaction()
        try {
            val lastCommittedScan = db.query(
                "index_meta", arrayOf("value"), "key = ?",
                arrayOf("last_scan_started_at"), null, null, null
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).toLongOrNull() ?: 0L else 0L
            }
            if (!MediaScanOrderPolicy.shouldCommit(scanStartedAt, lastCommittedScan)) {
                db.setTransactionSuccessful()
                return false
            }
            items.forEach { item ->
                val uri = item.uri.toString()
                val previous = db.query(
                    "media_index",
                    arrayOf("display_name", "mime_type", "date_modified", "size_bytes"),
                    "uri = ?",
                    arrayOf(uri),
                    null,
                    null,
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        listOf(
                            cursor.getString(0),
                            cursor.getString(1),
                            cursor.getLong(2).toString(),
                            cursor.getLong(3).toString()
                        )
                    } else null
                }
                val changed = previous == null ||
                    previous[0] != item.name ||
                    previous[1] != item.mimeType ||
                    previous[2] != item.dateModified.toString() ||
                    previous[3] != item.sizeBytes.toString()
                val values = ContentValues().apply {
                    put("media_id", item.id)
                    put("display_name", item.name)
                    put("mime_type", item.mimeType)
                    put("date_added", item.dateAdded)
                    put("date_modified", item.dateModified)
                    put("size_bytes", item.sizeBytes)
                    put("bucket_id", item.bucketId)
                    put("bucket_name", item.bucketName)
                    put("relative_path", item.relativePath)
                    put("kind", item.kind.name)
                    put("last_seen_generation", generation)
                    if (changed) {
                        putNull("embedding")
                        putNull("embedding_model")
                        put("embedding_status", "pending")
                    }
                }
                if (previous == null) {
                    values.put("uri", uri)
                    db.insertOrThrow("media_index", null, values)
                } else {
                    db.update("media_index", values, "uri = ?", arrayOf(uri))
                }
            }
            if (removeMissing) {
                db.delete("media_index", "last_seen_generation != ?", arrayOf(generation.toString()))
            }
            val meta = ContentValues().apply {
                put("key", "last_scan_at")
                put("value", System.currentTimeMillis().toString())
            }
            db.insertWithOnConflict("index_meta", null, meta, SQLiteDatabase.CONFLICT_REPLACE)
            val scanMeta = ContentValues().apply {
                put("key", "last_scan_started_at")
                put("value", scanStartedAt.toString())
            }
            db.insertWithOnConflict("index_meta", null, scanMeta, SQLiteDatabase.CONFLICT_REPLACE)
            if (fullReconciliation) {
                val fullScanMeta = ContentValues().apply {
                    put("key", "last_full_reconciliation_at")
                    put("value", scanStartedAt.toString())
                }
                db.insertWithOnConflict("index_meta", null, fullScanMeta, SQLiteDatabase.CONFLICT_REPLACE)
            }
            if (checkpoint != null) {
                val generationMeta = ContentValues().apply {
                    put("key", "media_store_generation")
                    put("value", checkpoint.generation.toString())
                }
                db.insertWithOnConflict("index_meta", null, generationMeta, SQLiteDatabase.CONFLICT_REPLACE)
                val versionMeta = ContentValues().apply {
                    put("key", "media_store_version")
                    put("value", checkpoint.volumeVersion.orEmpty())
                }
                db.insertWithOnConflict("index_meta", null, versionMeta, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun mediaStoreCheckpoint(): MediaStoreCheckpoint? {
        val db = readableDatabase
        fun value(key: String): String? = db.query(
            "index_meta", arrayOf("value"), "key = ?", arrayOf(key), null, null, null
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        val generation = value("media_store_generation")?.toLongOrNull() ?: return null
        if (generation <= 0L) return null
        return MediaStoreCheckpoint(generation, value("media_store_version")?.takeIf { it.isNotBlank() })
    }

    fun pendingEmbeddingItems(modelId: String, limit: Int = 16): List<MediaItem> {
        require(limit > 0)
        val columns = arrayOf(
            "media_id", "uri", "display_name", "mime_type", "date_added",
            "bucket_id", "bucket_name", "relative_path", "kind", "date_modified", "size_bytes"
        )
        val db = writableDatabase
        val outdated = ContentValues().apply {
            putNull("embedding")
            put("embedding_status", "pending")
        }
        db.update(
            "media_index",
            outdated,
            "embedding_model IS NULL OR embedding_model != ?",
            arrayOf(modelId)
        )
        return db.query(
            "media_index",
            columns,
            "embedding_status = ?",
            arrayOf("pending"),
            null,
            null,
            "date_added DESC",
            limit.toString()
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val kind = runCatching { MediaKind.valueOf(cursor.getString(8)) }.getOrNull() ?: continue
                    add(
                        MediaItem(
                            id = cursor.getLong(0),
                            uri = Uri.parse(cursor.getString(1)),
                            name = cursor.getString(2),
                            mimeType = cursor.getString(3),
                            dateAdded = cursor.getLong(4),
                            bucketId = cursor.getString(5),
                            bucketName = cursor.getString(6),
                            relativePath = cursor.getString(7),
                            kind = kind,
                            dateModified = cursor.getLong(9),
                            sizeBytes = cursor.getLong(10)
                        )
                    )
                }
            }
        }
    }

    fun storeEmbedding(
        uri: String,
        dateModified: Long,
        sizeBytes: Long,
        modelId: String,
        embedding: FloatArray
    ): Boolean {
        val normalized = EmbeddingVectorCodec.normalize(embedding)
        val values = ContentValues().apply {
            put("embedding", EmbeddingVectorCodec.encode(normalized))
            put("embedding_model", modelId)
            put("embedding_status", "ready")
        }
        return writableDatabase.update(
            "media_index",
            values,
            "uri = ? AND date_modified = ? AND size_bytes = ?",
            arrayOf(uri, dateModified.toString(), sizeBytes.toString())
        ) > 0
    }

    fun markEmbeddingFailed(
        uri: String,
        dateModified: Long,
        sizeBytes: Long,
        modelId: String
    ): Boolean {
        val values = ContentValues().apply {
            putNull("embedding")
            put("embedding_model", modelId)
            put("embedding_status", "failed")
        }
        return writableDatabase.update(
            "media_index",
            values,
            "uri = ? AND date_modified = ? AND size_bytes = ?",
            arrayOf(uri, dateModified.toString(), sizeBytes.toString())
        ) > 0
    }

    fun retryFailedEmbeddings(): Int {
        val values = ContentValues().apply {
            putNull("embedding")
            putNull("embedding_model")
            put("embedding_status", "pending")
        }
        return writableDatabase.update(
            "media_index",
            values,
            "embedding_status = ?",
            arrayOf("failed")
        )
    }

    fun searchEmbeddings(
        queryEmbedding: FloatArray,
        modelId: String,
        limit: Int = 100
    ): List<MediaIndexHit> {
        require(limit > 0)
        val queryVector = EmbeddingVectorCodec.normalize(queryEmbedding)
        val columns = arrayOf(
            "media_id", "uri", "display_name", "mime_type", "date_added",
            "bucket_id", "bucket_name", "relative_path", "kind", "date_modified",
            "size_bytes", "embedding"
        )
        // Keep only the best results in memory. Large libraries can contain tens of
        // thousands of embeddings, so retaining and sorting every MediaItem is wasteful.
        val bestHits = java.util.PriorityQueue<MediaIndexHit>(compareBy { it.score })
        readableDatabase.query(
            "media_index",
            columns,
            "embedding_status = ? AND embedding_model = ? AND embedding IS NOT NULL",
            arrayOf("ready", modelId),
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val embedding = EmbeddingVectorCodec.decode(cursor.getBlob(11)) ?: continue
                if (embedding.size != queryVector.size) continue
                val score = EmbeddingVectorCodec.cosineSimilarity(queryVector, embedding)
                if (bestHits.size >= limit && score <= (bestHits.peek()?.score ?: Float.NEGATIVE_INFINITY)) continue
                val kind = runCatching { MediaKind.valueOf(cursor.getString(8)) }.getOrNull() ?: continue
                val item = MediaItem(
                    id = cursor.getLong(0),
                    uri = Uri.parse(cursor.getString(1)),
                    name = cursor.getString(2),
                    mimeType = cursor.getString(3),
                    dateAdded = cursor.getLong(4),
                    bucketId = cursor.getString(5),
                    bucketName = cursor.getString(6),
                    relativePath = cursor.getString(7),
                    kind = kind,
                    dateModified = cursor.getLong(9),
                    sizeBytes = cursor.getLong(10)
                )
                if (bestHits.size >= limit) bestHits.poll()
                bestHits.add(MediaIndexHit(item, score))
            }
        }
        return bestHits.toList().sortedByDescending { it.score }
    }

    fun lastFullReconciliationAt(): Long {
        return readableDatabase.query(
            "index_meta", arrayOf("value"), "key = ?",
            arrayOf("last_full_reconciliation_at"), null, null, null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).toLongOrNull() ?: 0L else 0L
        }
    }

    fun allMedia(): List<MediaItem> {
        val columns = arrayOf(
            "media_id", "uri", "display_name", "mime_type", "date_added",
            "bucket_id", "bucket_name", "relative_path", "kind", "date_modified", "size_bytes"
        )
        return readableDatabase.query(
            "media_index", columns, null, null, null, null, "date_added DESC"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val kind = runCatching { MediaKind.valueOf(cursor.getString(8)) }.getOrNull() ?: continue
                    add(MediaItem(
                        id = cursor.getLong(0),
                        uri = Uri.parse(cursor.getString(1)),
                        name = cursor.getString(2),
                        mimeType = cursor.getString(3),
                        dateAdded = cursor.getLong(4),
                        bucketId = cursor.getString(5),
                        bucketName = cursor.getString(6),
                        relativePath = cursor.getString(7),
                        kind = kind,
                        dateModified = cursor.getLong(9),
                        sizeBytes = cursor.getLong(10)
                    ))
                }
            }
        }
    }

    fun stats(): MediaIndexStats {
        val db = readableDatabase
        fun countWhere(where: String): Int = db.rawQuery(
            "SELECT COUNT(*) FROM media_index WHERE $where", null
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

        val total = db.rawQuery("SELECT COUNT(*) FROM media_index", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val pending = countWhere("embedding_status = 'pending'")
        val ready = countWhere("embedding_status = 'ready'")
        val failed = countWhere("embedding_status = 'failed'")
        val lastScan = db.query(
            "index_meta", arrayOf("value"), "key = ?",
            arrayOf("last_scan_at"), null, null, null
        ).use {
            if (it.moveToFirst()) it.getString(0).toLongOrNull() ?: 0L else 0L
        }
        return MediaIndexStats(total, pending, lastScan, ready, failed)
    }
}
