package com.solson.inference.nativeengine

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.solson.core.resources.MemoryPressureLevel
import com.solson.core.resources.MemorySnapshot
import com.solson.core.resources.MemorySnapshotProvider
import com.solson.core.resources.ProcStatusParser
import com.solson.core.resources.ProcessFootprintSnapshot
import com.solson.core.resources.TrimMemoryClassifier
import java.io.File

/**
 * Android implementation of [MemorySnapshotProvider].
 *
 * Keeps JVM used heap, native heap allocated, VmRSS (/proc/self/status), and
 * Total PSS (Debug.MemoryInfo) strictly SEPARATE in [ProcessFootprintSnapshot].
 * None of these overlapping process values are summed or added to availMemMb.
 */
class AndroidMemorySnapshotProvider(
    private val context: Context
) : MemorySnapshotProvider {

    data class TrimEvent(val level: MemoryPressureLevel, val epoch: Long)

    private val stateLock = Any()
    private var currentPressureLevel: MemoryPressureLevel = MemoryPressureLevel.NONE
    private var lowMemoryCallbackActive: Boolean = false
    private var pressureEpoch: Long = 0L

    fun recordTrimMemory(level: Int): TrimEvent {
        val classified = TrimMemoryClassifier.classify(level)
        val epoch = synchronized(stateLock) {
            val next = MemoryPressureLevel.nextActiveLevel(currentPressureLevel, classified)
            if (classified.isMemoryPressure || next != currentPressureLevel) {
                currentPressureLevel = next
                pressureEpoch += 1L
            }
            pressureEpoch
        }
        return TrimEvent(level = classified, epoch = epoch)
    }

    fun onTrimMemory(level: Int): MemoryPressureLevel = recordTrimMemory(level).level

    fun recordLowMemory(): Long = synchronized(stateLock) {
        lowMemoryCallbackActive = true
        currentPressureLevel = MemoryPressureLevel.nextActiveLevel(
            currentPressureLevel,
            MemoryPressureLevel.RUNNING_CRITICAL
        )
        pressureEpoch += 1L
        pressureEpoch
    }

    fun clearTransientPressureIfHealthy(): Long? {
        val epochBeforeRead = synchronized(stateLock) { pressureEpoch }
        val info = readActivityMemoryInfo() ?: return null
        if (info.lowMemory) return null

        return synchronized(stateLock) {
            if (pressureEpoch != epochBeforeRead) {
                null
            } else {
                lowMemoryCallbackActive = false
                currentPressureLevel = MemoryPressureLevel.NONE
                pressureEpoch += 1L
                pressureEpoch
            }
        }
    }

    override fun capture(sourceLabel: String): MemorySnapshot {
        val info = readActivityMemoryInfo()
        val availMb = (info?.availMem ?: 0L) / BYTES_PER_MB
        val totalMb = (info?.totalMem ?: 0L) / BYTES_PER_MB
        val thresholdMb = (info?.threshold ?: 0L) / BYTES_PER_MB
        val osLowMemory = info?.lowMemory ?: false

        val (snapshotPressure, snapshotLowMemoryCallback) = synchronized(stateLock) {
            currentPressureLevel to lowMemoryCallbackActive
        }

        val footprint = ProcessFootprintSnapshot(
            jvmUsedMb = readJvmUsedMb(),
            nativeHeapAllocatedMb = readNativeHeapAllocatedMb(),
            vmRssMb = readVmRssMb(),
            totalPssMb = readTotalPssMb()
        )

        return MemorySnapshot(
            availMemMb = availMb.coerceAtLeast(0L),
            totalMemMb = totalMb.coerceAtLeast(0L),
            thresholdMb = thresholdMb.coerceAtLeast(0L),
            lowMemory = osLowMemory || snapshotLowMemoryCallback,
            pressureLevel = snapshotPressure,
            processFootprint = footprint,
            capturedAtEpochMs = System.currentTimeMillis(),
            sourceLabel = sourceLabel
        )
    }

    private fun readActivityMemoryInfo(): ActivityManager.MemoryInfo? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return null
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    }

    private fun readJvmUsedMb(): Long {
        val rt = Runtime.getRuntime()
        val usedBytes = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        return usedBytes / BYTES_PER_MB
    }

    private fun readNativeHeapAllocatedMb(): Long =
        Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L) / BYTES_PER_MB

    private fun readVmRssMb(): Long? = runCatching {
        val statusText = File("/proc/self/status").readText()
        ProcStatusParser.parseVmRssMb(statusText)
    }.getOrNull()

    private fun readTotalPssMb(): Long? = runCatching {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val totalPssKb = memInfo.totalPss
        if (totalPssKb >= 0) totalPssKb.toLong() / KB_PER_MB else null
    }.getOrNull()

    private companion object {
        const val KB_PER_MB = 1024L
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
