package com.multiai.core.common.time

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Tracks authoritative UTC server time offset to protect voucher expiry UX
 * against local device clock manipulation.
 *
 * Server remains the final authority for voucher validity.
 */
object ServerClock {
    private val serverOffsetMs = AtomicLong(0L)
    const val GRACE_WARNING_THRESHOLD_MS: Long = 24L * 60L * 60L * 1000L

    fun syncWithServerUtc(serverEpochMs: Long, localEpochMs: Long = System.currentTimeMillis()) {
        if (serverEpochMs > 0L) {
            serverOffsetMs.set(serverEpochMs - localEpochMs)
        }
    }

    fun nowUtcMs(localEpochMs: Long = System.currentTimeMillis()): Long {
        return localEpochMs + serverOffsetMs.get()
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

    fun clockSkewDetected(): Boolean = abs(serverOffsetMs.get()) > 5L * 60L * 1000L
}
