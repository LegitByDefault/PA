package com.legitbydefault.mymedia.semantic

import android.content.Context

/** Shares one pair of ONNX sessions between background indexing and foreground search. */
object TinyClipEncoderProvider {
    private val lock = Any()

    @Volatile
    private var instance: TinyClipEncoder? = null

    fun get(context: Context): TinyClipEncoder {
        instance?.let { return it }
        synchronized(lock) {
            instance?.let { return it }
            return TinyClipEncoder(context.applicationContext).also { instance = it }
        }
    }
}
