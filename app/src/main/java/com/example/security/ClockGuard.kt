package com.example.security

import android.os.SystemClock

sealed interface ClockStatus {
    data class Valid(val trustedNowMs: Long) : ClockStatus
    data object Tampered : ClockStatus
}

class ClockGuard(private val vault: VaultStore) {

    private val lock = Any()
    private var lastPersistedWallMs = Long.MIN_VALUE
    private var lastPersistedElapsedMs = Long.MIN_VALUE
    private var lastPersistedBootCount = Int.MIN_VALUE
    private var hasPersistedCheckpoint = false

    fun checkAndAdvanceClock(
        nowWallMs: Long = System.currentTimeMillis(),
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime(),
        bootCount: Int = -1
    ): ClockStatus = synchronized(lock) {
        val alreadyTampered = vault.getBoolean(KEY_TAMPERED, false)
        val maxSeenWallMs = vault.getLong(KEY_MAX_WALL_MS, 0L)
        val lastWallMs = vault.getLong(KEY_LAST_WALL_MS, 0L)
        val lastElapsedMs = vault.getLong(KEY_LAST_ELAPSED_MS, 0L)
        val lastBootCount = vault.getInt(KEY_LAST_BOOT_COUNT, -1)

        // If device clock rolled backward beyond 2 minutes tolerance
        if (maxSeenWallMs > 0L && nowWallMs + BACKWARD_TOLERANCE_MS < maxSeenWallMs) {
            vault.putBoolean(KEY_TAMPERED, true)
            vault.flushWrites()
            hasPersistedCheckpoint = false
            return ClockStatus.Tampered
        }

        // Same boot session monotonic progression check (skip if boot count changed across reboot)
        val sameBoot = bootCount < 0 || lastBootCount < 0 || bootCount == lastBootCount
        if (sameBoot && lastElapsedMs > 0L && elapsedRealtimeMs > lastElapsedMs && lastWallMs > 0L) {
            val deltaElapsed = elapsedRealtimeMs - lastElapsedMs
            val minExpectedWall = lastWallMs + deltaElapsed - SESSION_DRIFT_TOLERANCE_MS
            if (nowWallMs < minExpectedWall) {
                vault.putBoolean(KEY_TAMPERED, true)
                vault.flushWrites()
                hasPersistedCheckpoint = false
                return ClockStatus.Tampered
            }
        }

        // If previously tampered, only recover if wall time has caught up past maxSeenWallMs
        if (alreadyTampered && nowWallMs < maxSeenWallMs) {
            return ClockStatus.Tampered
        }

        val wallDelta = kotlin.math.abs(nowWallMs - lastPersistedWallMs)
        val elapsedDelta = kotlin.math.abs(elapsedRealtimeMs - lastPersistedElapsedMs)
        val bootChanged = bootCount >= 0 && bootCount != lastPersistedBootCount
        val needsPersist = !hasPersistedCheckpoint ||
            alreadyTampered ||
            wallDelta >= ANCHOR_PERSIST_INTERVAL_MS ||
            elapsedDelta >= ANCHOR_PERSIST_INTERVAL_MS ||
            bootChanged

        if (needsPersist) {
            if (alreadyTampered || !hasPersistedCheckpoint) {
                vault.putBoolean(KEY_TAMPERED, false)
            }
            val newMaxWall = maxOf(maxSeenWallMs, nowWallMs)
            if (newMaxWall != maxSeenWallMs) {
                vault.putLong(KEY_MAX_WALL_MS, newMaxWall)
            }
            vault.putLong(KEY_LAST_WALL_MS, nowWallMs)
            vault.putLong(KEY_LAST_ELAPSED_MS, elapsedRealtimeMs)
            if (bootCount >= 0) vault.putInt(KEY_LAST_BOOT_COUNT, bootCount)
            lastPersistedWallMs = nowWallMs
            lastPersistedElapsedMs = elapsedRealtimeMs
            lastPersistedBootCount = bootCount
            hasPersistedCheckpoint = true
        }
        ClockStatus.Valid(nowWallMs)
    }

    fun resetAnchorOnFreshActivation(
        nowWallMs: Long = System.currentTimeMillis(),
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime(),
        bootCount: Int = -1
    ) = resetAnchor(nowWallMs, elapsedRealtimeMs, bootCount)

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
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime(),
        bootCount: Int = -1
    ) = synchronized(lock) {
        vault.putBoolean(KEY_TAMPERED, false)
        vault.putLong(KEY_MAX_WALL_MS, nowWallMs)
        vault.putLong(KEY_LAST_WALL_MS, nowWallMs)
        vault.putLong(KEY_LAST_ELAPSED_MS, elapsedRealtimeMs)
        if (bootCount >= 0) vault.putInt(KEY_LAST_BOOT_COUNT, bootCount)
        vault.flushWrites()
        lastPersistedWallMs = nowWallMs
        lastPersistedElapsedMs = elapsedRealtimeMs
        lastPersistedBootCount = bootCount
        hasPersistedCheckpoint = true
    }

    fun isTampered(): Boolean = synchronized(lock) { vault.getBoolean(KEY_TAMPERED, false) }

    companion object {
        private const val KEY_MAX_WALL_MS = "cg_max_wall_ms"
        private const val KEY_LAST_WALL_MS = "cg_last_wall_ms"
        private const val KEY_LAST_ELAPSED_MS = "cg_last_elapsed_ms"
        private const val KEY_LAST_BOOT_COUNT = "cg_last_boot_count"
        private const val KEY_TAMPERED = "cg_tampered"

        private const val BACKWARD_TOLERANCE_MS = 120_000L // 2 minutes
        private const val SESSION_DRIFT_TOLERANCE_MS = 180_000L // 3 minutes
        private const val ANCHOR_PERSIST_INTERVAL_MS = 15_000L
    }
}
