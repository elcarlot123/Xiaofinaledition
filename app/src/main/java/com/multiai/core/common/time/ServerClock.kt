package com.multiai.core.common.time

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Uses Cloudflare's UTC time as the anchor and Android's monotonic elapsed clock
 * while this process is alive. Changing the device wall clock cannot extend the
 * local countdown. The Worker remains the final authority for every chat request.
 *
 * A process restart clears this in-memory anchor; the app must sync again through
 * /v1/voucher/refresh before treating the local countdown as authoritative.
 */
object ServerClock {
    private val serverEpochAnchorMs = AtomicLong(0L)
    private val elapsedRealtimeAnchorMs = AtomicLong(0L)
    private val serverOffsetMs = AtomicLong(0L)
    private val synced = AtomicBoolean(false)

    const val GRACE_WARNING_THRESHOLD_MS: Long = 24L * 60L * 60L * 1000L

    // Robolectric/JVM environments may not provide Android SystemClock.
    // nanoTime is monotonic too, so it is a safe test/runtime fallback.
    private fun elapsedRealtimeMs(): Long = runCatching {
        SystemClock.elapsedRealtime()
    }.getOrElse {
        System.nanoTime() / 1_000_000L
    }

    fun syncWithServerUtc(serverEpochMs: Long, localEpochMs: Long = System.currentTimeMillis()) {
        if (serverEpochMs <= 0L) return

        serverOffsetMs.set(serverEpochMs - localEpochMs)
        serverEpochAnchorMs.set(serverEpochMs)
        elapsedRealtimeAnchorMs.set(elapsedRealtimeMs())
        synced.set(true)
    }

    fun isSynced(): Boolean = synced.get()

    fun nowUtcMs(localEpochMs: Long = System.currentTimeMillis()): Long {
        if (!synced.get()) return localEpochMs
        val elapsedDelta = (elapsedRealtimeMs() - elapsedRealtimeAnchorMs.get()).coerceAtLeast(0L)
        return serverEpochAnchorMs.get() + elapsedDelta
    }

    fun remainingMs(expiresAtUtcMs: Long?): Long? {
        if (expiresAtUtcMs == null) return null
        return expiresAtUtcMs - nowUtcMs()
    }

    fun isWithinGraceWindow(expiresAtUtcMs: Long?): Boolean {
        val rem = remainingMs(expiresAtUtcMs) ?: return false
        return rem in 1L..GRACE_WARNING_THRESHOLD_MS
    }

    fun isExpired(expiresAtUtcMs: Long?): Boolean {
        val rem = remainingMs(expiresAtUtcMs) ?: return false
        return rem <= 0L
    }

    fun formatRemainingShort(expiresAtUtcMs: Long?): String {
        val rem = remainingMs(expiresAtUtcMs) ?: return "No expiry"
        if (rem <= 0L) return "Expired"
        val totalMinutes = rem / 60_000L
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0L -> "${days}d ${hours}h left"
            hours > 0L -> "${hours}h ${minutes}m left"
            else -> "${minutes.coerceAtLeast(1L)}m left"
        }
    }

    fun clockSkewDetected(): Boolean = synced.get() && abs(serverOffsetMs.get()) > 5L * 60L * 1000L
}
