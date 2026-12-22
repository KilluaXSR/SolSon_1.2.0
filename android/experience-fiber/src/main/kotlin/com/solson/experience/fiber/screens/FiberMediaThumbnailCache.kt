package com.solson.experience.fiber.screens

import android.graphics.Bitmap
import android.util.LruCache

/**
 * Bounded 8 MiB in-memory thumbnail cache for Fiber Media Library.
 * Never calls Bitmap.recycle() so Compose ImageBitmap rendering stays safe.
 */
object FiberMediaThumbnailCache {
    private const val MAX_BYTES = 8 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }

    fun clear() {
        cache.evictAll()
    }
}
