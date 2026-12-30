package com.example.sms

/**
 * Pure policy + shared rate-limiter for keeping [NotificationRelayService] bound reliably across
 * process kills, app updates, Doze, and OEM binder drops without spamming Android's
 * [android.service.notification.NotificationListenerService.requestRebind] or component toggles.
 */
object ListenerRecoveryPolicy {

    const val MIN_REBIND_INTERVAL_MS = 10_000L
    const val COMPONENT_RESET_COOLDOWN_MS = 5L * 60L * 1000L
    const val FAILURES_BEFORE_COMPONENT_RESET = 2
    const val DEFAULT_REBIND_WAIT_MS = 4_000L

    enum class RecoveryAction {
        NONE,
        REQUEST_REBIND,
        COMPONENT_TOGGLE_RESET
    }

    @Volatile
    private var lastRebindAtMs: Long = 0L

    @Volatile
    private var lastComponentResetAtMs: Long = 0L

    @Volatile
    private var consecutiveFailures: Int = 0

    private val lock = Any()

    /**
     * Pure decision function so every throttling, escalation, and cooldown branch is unit-tested.
     */
    fun decide(
        accessGranted: Boolean,
        connected: Boolean,
        lastRebindMs: Long,
        lastResetMs: Long,
        consecutiveFailures: Int,
        nowMs: Long,
        force: Boolean = false,
        allowComponentReset: Boolean = true
    ): RecoveryAction {
        if (!accessGranted || connected) return RecoveryAction.NONE

        val resetCooldownElapsed = lastResetMs <= 0L || (nowMs - lastResetMs) >= COMPONENT_RESET_COOLDOWN_MS
        if (allowComponentReset &&
            resetCooldownElapsed &&
            (force || consecutiveFailures >= FAILURES_BEFORE_COMPONENT_RESET)
        ) {
            return RecoveryAction.COMPONENT_TOGGLE_RESET
        }

        val rebindCooldownElapsed = lastRebindMs <= 0L || (nowMs - lastRebindMs) >= MIN_REBIND_INTERVAL_MS
        if (force || rebindCooldownElapsed) {
            return RecoveryAction.REQUEST_REBIND
        }

        return RecoveryAction.NONE
    }

    fun decideAndRecord(
        accessGranted: Boolean,
        connected: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false,
        allowComponentReset: Boolean = true
    ): RecoveryAction = synchronized(lock) {
        val action = decide(
            accessGranted = accessGranted,
            connected = connected,
            lastRebindMs = lastRebindAtMs,
            lastResetMs = lastComponentResetAtMs,
            consecutiveFailures = consecutiveFailures,
            nowMs = nowMs,
            force = force,
            allowComponentReset = allowComponentReset
        )
        when (action) {
            RecoveryAction.REQUEST_REBIND -> {
                lastRebindAtMs = nowMs
            }
            RecoveryAction.COMPONENT_TOGGLE_RESET -> {
                lastRebindAtMs = nowMs
                lastComponentResetAtMs = nowMs
            }
            RecoveryAction.NONE -> Unit
        }
        action
    }

    fun canComponentResetNow(nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        lastComponentResetAtMs <= 0L || (nowMs - lastComponentResetAtMs) >= COMPONENT_RESET_COOLDOWN_MS
    }

    fun markComponentResetNow(nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        lastComponentResetAtMs = nowMs
        lastRebindAtMs = nowMs
    }

    fun onConnected() = synchronized(lock) {
        consecutiveFailures = 0
    }

    fun onDisconnectedOrFailed() = synchronized(lock) {
        if (consecutiveFailures < Int.MAX_VALUE) {
            consecutiveFailures++
        }
    }

    internal fun resetForTest() = synchronized(lock) {
        lastRebindAtMs = 0L
        lastComponentResetAtMs = 0L
        consecutiveFailures = 0
    }
}
