package com.solson.experience.fiber.signature

import android.graphics.Bitmap
import com.solson.core.resources.MemoryPressureLevel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe owner of cached Signature Visual bitmaps.
 *
 * Uses generation gating so background renders completing after an eviction or
 * [releaseAll] are dropped without reviving stale allocations. Never invokes
 * [Bitmap.recycle], avoiding crashes if Compose draws an in-flight ImageBitmap.
 */
object SignatureCacheManager {
    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val inFlight = AtomicBoolean(false)

    private val entries = LinkedHashMap<String, Bitmap>(4, 0.75f, true)
    private var maxEntries: Int = 2

    fun currentGeneration(): Long = generation.get()

    fun get(key: String): Bitmap? = synchronized(lock) {
        entries[key]
    }

    fun tryBeginGeneration(): Boolean = inFlight.compareAndSet(false, true)

    fun finishGeneration() {
        inFlight.set(false)
    }

    fun putIfCurrent(key: String, bitmap: Bitmap, expectedGeneration: Long): Boolean {
        synchronized(lock) {
            if (generation.get() != expectedGeneration) {
                return false
            }
            entries[key] = bitmap
            while (entries.size > maxEntries) {
                val eldest = entries.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                }
            }
            return true
        }
    }

    fun applyPressure(level: MemoryPressureLevel, lowMemoryActive: Boolean) {
        if (lowMemoryActive) {
            releaseAll()
            return
        }
        when (level) {
            MemoryPressureLevel.RUNNING_LOW,
            MemoryPressureLevel.RUNNING_CRITICAL,
            MemoryPressureLevel.BACKGROUND_MODERATE,
            MemoryPressureLevel.BACKGROUND_COMPLETE -> {
                releaseAll()
            }
            MemoryPressureLevel.UI_HIDDEN,
            MemoryPressureLevel.RUNNING_MODERATE,
            MemoryPressureLevel.BACKGROUND -> {
                synchronized(lock) {
                    maxEntries = 1
                    generation.incrementAndGet()
                    while (entries.size > 1) {
                        val it = entries.entries.iterator()
                        if (it.hasNext()) {
                            it.next()
                            it.remove()
                        }
                    }
                }
            }
            MemoryPressureLevel.NONE,
            MemoryPressureLevel.UNKNOWN -> {
                synchronized(lock) {
                    maxEntries = 2
                }
            }
        }
    }

    fun releaseAll() {
        synchronized(lock) {
            generation.incrementAndGet()
            entries.clear()
        }
    }
}
