package com.legitbydefault.mymedia

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class MediaIndexStats(
    val mediaCount: Int,
    val awaitingEmbeddingCount: Int,
    val lastScanAt: Long
)

class MediaIndexDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "my_media_index.db", null, 1) {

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
                embedding_model TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE index_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema changes must preserve local embeddings; add explicit migrations here.
    }

    fun sync(items: List<MediaItem>, removeMissing: Boolean, scanStartedAt: Long): Boolean {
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
            // A scan that began earlier must never overwrite a newer snapshot or delete its rows.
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
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun stats(): MediaIndexStats {
        val db = readableDatabase
        val total = db.rawQuery("SELECT COUNT(*) FROM media_index", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val pending = db.rawQuery("SELECT COUNT(*) FROM media_index WHERE embedding IS NULL", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val lastScan = db.query("index_meta", arrayOf("value"), "key = ?", arrayOf("last_scan_at"), null, null, null).use {
            if (it.moveToFirst()) it.getString(0).toLongOrNull() ?: 0L else 0L
        }
        return MediaIndexStats(total, pending, lastScan)
    }
}
