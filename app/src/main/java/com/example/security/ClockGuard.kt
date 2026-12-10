package com.example.security

import android.os.SystemClock

sealed interface ClockStatus {
    data class Valid(val trustedNowMs: Long) : ClockStatus
    data object Tampered : ClockStatus
}

class ClockGuard(private val vault: VaultStore) {

    fun checkAndAdvanceClock(
        nowWallMs: Long = System.currentTimeMillis(),
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ): ClockStatus {
        val alreadyTampered = vault.getBoolean(KEY_TAMPERED, false)
        val maxSeenWallMs = vault.getLong(KEY_MAX_WALL_MS, 0L)
        val lastWallMs = vault.getLong(KEY_LAST_WALL_MS, 0L)
        val lastElapsedMs = vault.getLong(KEY_LAST_ELAPSED_MS, 0L)

        // If device clock rolled backward beyond 2 minutes tolerance
        if (maxSeenWallMs > 0L && nowWallMs + BACKWARD_TOLERANCE_MS < maxSeenWallMs) {
            vault.putBoolean(KEY_TAMPERED, true)
            return ClockStatus.Tampered
        }

        // Same boot session monotonic progression check
        if (lastElapsedMs > 0L && elapsedRealtimeMs > lastElapsedMs && lastWallMs > 0L) {
            val deltaElapsed = elapsedRealtimeMs - lastElapsedMs
            val minExpectedWall = lastWallMs + deltaElapsed - SESSION_DRIFT_TOLERANCE_MS
            if (nowWallMs < minExpectedWall) {
                vault.putBoolean(KEY_TAMPERED, true)
                return ClockStatus.Tampered
            }
        }

        // If previously tampered, only recover if wall time has caught up past maxSeenWallMs
        if (alreadyTampered && nowWallMs < maxSeenWallMs) {
            return ClockStatus.Tampered
        }

        vault.putBoolean(KEY_TAMPERED, false)
        val newMaxWall = maxOf(maxSeenWallMs, nowWallMs)
        vault.putLong(KEY_MAX_WALL_MS, newMaxWall)
        vault.putLong(KEY_LAST_WALL_MS, nowWallMs)
        vault.putLong(KEY_LAST_ELAPSED_MS, elapsedRealtimeMs)
        return ClockStatus.Valid(nowWallMs)
    }

    fun resetAnchorOnFreshActivation(
        nowWallMs: Long = System.currentTimeMillis(),
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ) = resetAnchor(nowWallMs, elapsedRealtimeMs)

    /**
     * Starts the clock anchor over from the current reading.
     *
     * The automatic recovery covers a clock that was set back: it clears once wall time passes the
     * highest value ever seen. It cannot cover a clock that was set forward, because that reading
     * became the highest ever seen and the real clock can never catch up. Without this the device
     * would stay flagged until its data was cleared, so an admin session can reset the anchor. The
     * reset is a deliberate, visible act, not a silent pass.
     */
    fun resetAnchor(
        nowWallMs: Long = System.currentTimeMillis(),
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ) {
        vault.putBoolean(KEY_TAMPERED, false)
        vault.putLong(KEY_MAX_WALL_MS, nowWallMs)
        vault.putLong(KEY_LAST_WALL_MS, nowWallMs)
        vault.putLong(KEY_LAST_ELAPSED_MS, elapsedRealtimeMs)
    }

    fun isTampered(): Boolean = vault.getBoolean(KEY_TAMPERED, false)

    companion object {
        private const val KEY_MAX_WALL_MS = "cg_max_wall_ms"
        private const val KEY_LAST_WALL_MS = "cg_last_wall_ms"
        private const val KEY_LAST_ELAPSED_MS = "cg_last_elapsed_ms"
        private const val KEY_TAMPERED = "cg_tampered"

        private const val BACKWARD_TOLERANCE_MS = 120_000L // 2 minutes
        private const val SESSION_DRIFT_TOLERANCE_MS = 180_000L // 3 minutes
    }
}
