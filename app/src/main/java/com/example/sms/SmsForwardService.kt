package com.example.sms

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.HisnApplication
import com.example.MainActivity
import com.example.R
import com.example.data.DispatchDestinationStore
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.OfflineExpiryEnforcer
import com.example.data.SaveOrigin
import com.example.data.SectionMatchMode
import com.example.data.SecurityRepository
import com.example.data.VaultBotStateStore
import com.example.data.channel.TelegramBotHttpTransport
import com.example.data.channel.TelegramChannel
import com.example.security.LicenseHeartbeatState
import com.example.security.OfflineEditionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SmsForwardService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The bot's own scope: a slow Telegram call must never touch the capture and forward path. */
    private val moneyBotScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var moneyBotJob: Job? = null
    private var retryLoopJob: Job? = null
    private var networkWakeJob: Job? = null
    private var smsObserverJob: Job? = null
    private var smsObserver: ContentObserver? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPruneAtMs = 0L
    private var lastInboxCatchUpAtMs = 0L
    private var lastHealthCheckAtMs = 0L
    @Volatile private var lastNotifiedText: String? = null
    @Volatile private var lastHadInternet = false
    @Volatile private var lastNetworkSignature: String = ""
    @Volatile private var explicitStop = false
    @Volatile private var forwardingActiveOnLastCheck = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isRunning.value = true
        explicitStop = false
        // The foreground notification is the service's life support: if the system refuses it,
        // drain any queued messages immediately before Android reclaims the background service.
        var foregroundStarted = false
        FrameworkCallbackGuard.guard {
            // Immediately enter foreground with lightweight notification (no Main-thread Keystore IO)
            startForegroundCompat(buildNotification(getString(R.string.service_notification_title), getString(R.string.service_notification_text_paused)))
            foregroundStarted = true
        }
        if (!foregroundStarted) {
            serviceScope.launch {
                FrameworkCallbackGuard.guard { drainWithWakeLock() }
            }
        }
        FrameworkCallbackGuard.guard { registerNetworkCallback() }
        FrameworkCallbackGuard.guard { registerSmsInboxObserver() }
        FrameworkCallbackGuard.guard { startRetryMonitorLoop() }
        FrameworkCallbackGuard.guard { startMoneyBotLoop() }
        runCatching { com.example.core.CrashGuard.consumeRecovery(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            // The service is restarted by the system all day, and everything below reads the vault,
            // the licence and the database. One throw here used to end the process, which meant the
            // forwarding stopped with the app that was supposed to do it.
            FrameworkCallbackGuard.guard {
                val app = applicationContext as? HisnApplication ?: return@guard
                val repo = app.securityRepository
                val expiryMessage = OfflineExpiryEnforcer(
                    edition = OfflineEditionStore(app.vault),
                    currentConfig = { repo.getForwardingConfig() },
                    saveConfig = { repo.saveForwardingConfig(it, SaveOrigin.INTERNAL) }
                ).enforce()
                if (expiryMessage != null) {
                    runCatching { AppHealthReporter.notifyPoolsOnce(this@SmsForwardService, expiryMessage) }
                }
                val config = repo.getForwardingConfig()
                val license = repo.evaluateActiveLicense()
                val audit = repo.runSecurityAudit()
                if (license is LicenseSessionState.ActiveUser && !audit.hasCriticalThreat && config.isForwardingEnabled) {
                    explicitStop = false
                    explicitStopRequested = false
                    forwardingActiveOnLastCheck = true
                    registerSmsInboxObserver()
                    if (config.notificationForwardingEnabled &&
                        PermissionsHelper.getSnapshot(app).notificationAccessGranted
                    ) {
                        if (NotificationRelayService.isEffectivelyConnected()) {
                            NotificationRelayService.sweepIfConnected()
                        } else {
                            val healed = NotificationRelayService.ensureConnectedAndWait(
                                context = this@SmsForwardService,
                                maxWaitMs = 3_500L,
                                allowComponentReset = true
                            )
                            if (!healed) {
                                runCatching { AppHealthReporter.notifyIfHealthChanged(this@SmsForwardService) }
                            }
                        }
                    }
                    runInboxCatchUpIfDue(app, config, System.currentTimeMillis())
                    refreshNotificationAsync()
                    drainWithWakeLock()
                } else {
                    forwardingActiveOnLastCheck = false
                    if (audit.hasCriticalThreat) {
                        runCatching { AppHealthReporter.notifyIfHealthChanged(this@SmsForwardService) }
                    }
                    if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
                        drainWithWakeLock()
                    }
                    stopSelfCleanly()
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerNetworkCallback() {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                FrameworkCallbackGuard.guard {
                    val caps = runCatching { manager.getNetworkCapabilities(network) }.getOrNull()
                    val sig = buildNetworkSignature(network, caps)
                    val wasConnected = lastHadInternet
                    val changed = sig != lastNetworkSignature
                    lastHadInternet = true
                    lastNetworkSignature = sig
                    if (changed || !wasConnected) {
                        TelegramChannel.evictConnections()
                        TelegramBotHttpTransport.evictConnections()
                        if (!wasConnected) {
                            OperationalEventLog.record(
                                this@SmsForwardService,
                                OperationalEventLog.Kind.RECOVERY,
                                "الشبكة",
                                "عاد الاتصال بالإنترنت",
                                "تم تحديث الاتصالات وبدء إرسال الرسائل المعلقة"
                            )
                            SmsFailureNotifier.reportRecovery(
                                this@SmsForwardService,
                                "عاد الاتصال بالإنترنت وتم تنشيط إرسال الرسائل المعلقة."
                            )
                        } else {
                            OperationalEventLog.record(
                                this@SmsForwardService,
                                OperationalEventLog.Kind.INFO,
                                "الشبكة",
                                "تغيّرت الشبكة أو VPN",
                                "تم تجديد الاتصال لضمان عدم انقطاع الإرسال"
                            )
                        }
                    }
                    scheduleNetworkFlush()
                }
            }

            override fun onLost(network: Network) {
                FrameworkCallbackGuard.guard {
                    val wasConnected = lastHadInternet
                    lastHadInternet = false
                    lastNetworkSignature = ""
                    TelegramChannel.evictConnections()
                    TelegramBotHttpTransport.evictConnections()
                    if (wasConnected) {
                        OperationalEventLog.record(
                            this@SmsForwardService,
                            OperationalEventLog.Kind.INFO,
                            "الشبكة",
                            "انقطع الاتصال مؤقتاً",
                            "الرسائل محفوظة في الطابور وستُرسل فور عودة الشبكة"
                        )
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                FrameworkCallbackGuard.guard {
                    val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val sig = buildNetworkSignature(network, capabilities)
                    val changed = sig != lastNetworkSignature
                    val wasConnected = lastHadInternet
                    if (changed) {
                        lastNetworkSignature = sig
                        TelegramChannel.evictConnections()
                        TelegramBotHttpTransport.evictConnections()
                    }
                    if (hasInternet && (!wasConnected || changed || validated)) {
                        lastHadInternet = true
                        if (!wasConnected) {
                            OperationalEventLog.record(
                                this@SmsForwardService,
                                OperationalEventLog.Kind.RECOVERY,
                                "الشبكة",
                                "عاد الاتصال بالإنترنت",
                                "تم تجديد الاتصال وجاري تصريف الطابور"
                            )
                            SmsFailureNotifier.reportRecovery(
                                this@SmsForwardService,
                                "عاد الاتصال بالإنترنت وتم استئناف الإرسال تلقائياً."
                            )
                        } else if (changed) {
                            OperationalEventLog.record(
                                this@SmsForwardService,
                                OperationalEventLog.Kind.INFO,
                                "الشبكة",
                                "تم تحديث مسار الشبكة/VPN",
                                "تم تفريغ الاتصالات القديمة لتفادي التعليق"
                            )
                        }
                        scheduleNetworkFlush()
                    } else if (!hasInternet) {
                        lastHadInternet = false
                    }
                }
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        connectivityManager = manager
        networkCallback = callback
    }

    private fun buildNetworkSignature(network: Network?, capabilities: NetworkCapabilities?): String {
        val vpn = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cell = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val net = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val valid = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        return "${network?.toString().orEmpty()}|v=$vpn|w=$wifi|c=$cell|i=$net|ok=$valid"
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
        networkCallback = null
        connectivityManager = null
    }

    /**
     * Watches the SMS provider directly so messages arriving while the default SMS app is open in
     * foreground (where Android suppresses shade notifications and may mark rows read immediately)
     * are still captured within a fraction of a second, deduplicated by the same inbox identity.
     */
    private fun registerSmsInboxObserver() {
        if (smsObserver != null) return
        if (!PermissionsHelper.hasSmsReadPermission(this)) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                FrameworkCallbackGuard.guard { onChange(selfChange, null) }
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                scheduleSmsInboxScan()
            }
        }
        contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        smsObserver = observer
    }

    private fun unregisterSmsInboxObserver() {
        val observer = smsObserver ?: return
        runCatching { contentResolver.unregisterContentObserver(observer) }
        smsObserver = null
    }

    private fun scheduleSmsInboxScan() {
        smsObserverJob?.cancel()
        smsObserverJob = serviceScope.launch {
            delay(SMS_OBSERVER_DEBOUNCE_MS)
            val powerMgr = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wakeLock = powerMgr?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hisn:sms_observer_wl")
            runCatching { wakeLock?.acquire(20_000L) }
            try {
                FrameworkCallbackGuard.guard {
                    val app = applicationContext as? HisnApplication ?: return@guard
                    if (!PermissionsHelper.hasSmsReadPermission(this@SmsForwardService)) return@guard
                    val repo = app.securityRepository
                    val config = repo.getForwardingConfig()
                    if (!config.isForwardingEnabled || !config.isSmsSourceReady || !config.isDestinationReady) {
                        return@guard
                    }
                    val license = repo.evaluateActiveLicense()
                    if (license !is LicenseSessionState.ActiveUser) return@guard
                    if (repo.runSecurityAudit().hasCriticalThreat) return@guard

                    val now = System.currentTimeMillis()
                    val written = SmsInboxCatchUp.run(
                        context = this@SmsForwardService,
                        securityRepo = repo,
                        config = config,
                        database = app.database,
                        nowMs = now
                    )
                    lastInboxCatchUpAtMs = now
                    if (written > 0) {
                        ScreenWake.wake(this@SmsForwardService)
                        drainWithWakeLock()
                        refreshNotificationAsync()
                    }
                }
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            }
        }
    }

    private fun scheduleNetworkFlush() {
        networkWakeJob?.cancel()
        networkWakeJob = serviceScope.launch {
            // Short settle delay so DNS/TLS is ready right after a Wi-Fi or mobile handoff.
            delay(NETWORK_SETTLE_DELAY_MS)
            FrameworkCallbackGuard.guard {
                val app = applicationContext as? HisnApplication ?: return@guard
                val dao = app.database.smsDispatchDao()
                val woken = dao.wakeDeferredForNetwork(System.currentTimeMillis())
                if (woken > 0 || dao.countQueued() > 0) {
                    drainWithWakeLock()
                    refreshNotificationAsync()
                }
            }
        }
    }

    /**
     * One long-poll loop per bot token, restarted whenever the destination list changes.
     *
     * It reads the destinations from the vault every [MONEY_BOT_SYNC_MS] and hands them to
     * [MoneyBotPollers], which owns the loops. Nothing here reads or writes the capture queue.
     */
    private fun startMoneyBotLoop() {
        moneyBotJob?.cancel()
        moneyBotJob = moneyBotScope.launch {
            val app = applicationContext as? HisnApplication ?: return@launch
            val transport = TelegramBotHttpTransport()
            val state = VaultBotStateStore(app.vault)
            val ledger = MoneyLedgerService(app.database.moneyLedgerDao())
            val poller = MoneyBotPoller(
                transport = transport,
                state = state,
                totalsReply = { direction -> ledger.totalsReply(direction) },
                resetBaseline = { direction -> ledger.resetBaseline(direction) },
                statusReply = {
                    BotWakeController.wakeAndBuildReport(this@SmsForwardService) {
                        serviceScope.launch { drainWithWakeLock() }
                    }
                }
            )
            activePollers?.stop()
            val pollers = MoneyBotPollers(
                scope = moneyBotScope,
                pollOnce = { destination -> poller.pollOnce(destination) },
                hello = { destination -> poller.greet(destination) },
                onFailure = { code ->
                    if (code == "telegram_conflict_409" &&
                        BotPoolCoordinator.shared.shouldSendImmediateAlert("poller", code, System.currentTimeMillis())
                    ) {
                        val reason = "تعارض في قراءة أوامر البوت (409): يوجد عميل آخر أو Webhook يستخدم نفس التوكن."
                        OperationalEventLog.record(
                            this@SmsForwardService,
                            OperationalEventLog.Kind.FAILURE,
                            "بوت تليجرام",
                            reason
                        )
                        SmsFailureNotifier.reportFailure(
                            context = this@SmsForwardService,
                            dispatchId = -1L,
                            targetPhone = "بوت تليجرام",
                            errorCode = -409,
                            reasonArabic = reason,
                            isSimTest = false
                        )
                    }
                }
            )
            activePollers = pollers
            val store = DispatchDestinationStore(app.vault)
            try {
                while (isActive) {
                    val bound = runCatching { store.load() }.getOrDefault(emptyList())
                        .filter { it.enabled }
                        .mapNotNull { it.telegramCredentials() }
                    pollers.sync(
                        bound.groupBy { it.botToken }.map { (token, chats) ->
                            MoneyBotPoller.BotDestination(token = token, chatIds = chats.map { it.chatId }.toSet())
                        }
                    )
                    delay(MONEY_BOT_SYNC_MS)
                }
            } finally {
                pollers.stop()
                if (activePollers === pollers) activePollers = null
            }
        }
    }

    private fun startRetryMonitorLoop() {
        retryLoopJob?.cancel()
        retryLoopJob = serviceScope.launch {
            var nextDelayMs = LOOP_INTERVAL_MS
            while (isActive) {
                delay(nextDelayMs)
                BotWakeController.recordServiceHeartbeat()
                val app = applicationContext as? HisnApplication ?: break
                var shouldBreak = false
                com.example.core.FaultGuard.guarded(
                    this@SmsForwardService,
                    com.example.core.FaultGuard.Feature.FORWARD_LOOP
                ) {
                    val repo = app.securityRepository
                    val audit = repo.runSecurityAudit()
                    // A token that lapsed stops forwarding here, even on a phone that is never opened.
                    val expiryMessage = OfflineExpiryEnforcer(
                        edition = OfflineEditionStore(app.vault),
                        currentConfig = { repo.getForwardingConfig() },
                        saveConfig = { repo.saveForwardingConfig(it, SaveOrigin.INTERNAL) }
                    ).enforce()
                    val license = repo.evaluateActiveLicense()
                    val config = repo.getForwardingConfig()
                    val now = System.currentTimeMillis()

                    if (expiryMessage != null) {
                        runCatching { AppHealthReporter.notifyPoolsOnce(this@SmsForwardService, expiryMessage) }
                    }

                    if (license !is LicenseSessionState.ActiveUser ||
                        audit.hasCriticalThreat ||
                        !config.isForwardingEnabled
                    ) {
                        if (audit.hasCriticalThreat) {
                            runCatching { AppHealthReporter.notifyIfHealthChanged(this@SmsForwardService) }
                        }
                        if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
                            drainWithWakeLock()
                        }
                        stopSelfCleanly()
                        shouldBreak = true
                        return@guarded
                    }

                    forwardingActiveOnLastCheck = true
                    SmsDispatcher(this@SmsForwardService).recoverStaleSending(now)
                    pruneRetainedBodiesIfDue(config, now)
                    runInboxCatchUpIfDue(app, config, now)
                    var listenerNeedsRecovery = false
                    if (config.notificationForwardingEnabled &&
                        PermissionsHelper.getSnapshot(app).notificationAccessGranted
                    ) {
                        if (NotificationRelayService.isEffectivelyConnected()) {
                            NotificationRelayService.sweepIfConnected()
                        } else {
                            val healed = NotificationRelayService.ensureConnectedAndWait(
                                context = this@SmsForwardService,
                                maxWaitMs = 3_500L,
                                allowComponentReset = true
                            )
                            listenerNeedsRecovery = !healed
                            if (!healed) {
                                runCatching { AppHealthReporter.notifyIfHealthChanged(this@SmsForwardService) }
                            }
                        }
                    }
                    if (now - lastHealthCheckAtMs >= HEALTH_CHECK_INTERVAL_MS) {
                        lastHealthCheckAtMs = now
                        runCatching { AppHealthReporter.notifyIfHealthChanged(this@SmsForwardService) }
                    }

                    drainWithWakeLock()
                    refreshNotificationAsync()
                    val queued = runCatching { app.database.smsDispatchDao().countQueued() }.getOrDefault(1)
                    nextDelayMs = nextLoopDelayMs(queued, listenerNeedsRecovery)
                }
                if (shouldBreak) break
                com.example.core.FaultGuard.guarded(
                    this@SmsForwardService,
                    com.example.core.FaultGuard.Feature.HEALTH_WATCH
                ) {
                    HealthStateWatch.check(this@SmsForwardService)
                }
            }
        }
    }

    /**
     * Picks up messages that arrived while the app was not listening. The broadcast is the fast
     * path; this is the safety net for a phone that was off, a force-stop, or a permission granted
     * after the message landed.
     */
    private suspend fun runInboxCatchUpIfDue(app: HisnApplication, config: ForwardingConfig, nowMs: Long) {
        if (nowMs - lastInboxCatchUpAtMs < INBOX_CATCH_UP_INTERVAL_MS) return
        lastInboxCatchUpAtMs = nowMs
        if (!config.isForwardingEnabled || !config.isSmsSourceReady || !config.isDestinationReady) return
        runCatching {
            SmsInboxCatchUp.run(
                context = this,
                securityRepo = app.securityRepository,
                config = config,
                database = app.database,
                nowMs = nowMs
            )
        }
    }

    private suspend fun pruneRetainedBodiesIfDue(config: ForwardingConfig, nowMs: Long) {
        if (nowMs - lastPruneAtMs < PRUNE_INTERVAL_MS) return
        lastPruneAtMs = nowMs
        runCatching { SmsDispatcher(this).pruneRetainedBodies(config.bodyRetentionDays, nowMs) }
    }

    private suspend fun drainWithWakeLock() {
        val powerMgr = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerMgr?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hisn:sms_dispatch_wl")
        runCatching { wakeLock?.acquire(45_000L) }
        try {
            SmsDispatcher(this).drainQueue()
            com.example.core.FaultGuard.guarded(
                this,
                com.example.core.FaultGuard.Feature.HEALTH_WATCH
            ) {
                HealthStateWatch.check(this)
            }
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    private fun refreshNotificationAsync() {
        val app = applicationContext as? HisnApplication ?: return
        val repo = app.securityRepository
        val license = repo.evaluateActiveLicense()
        val config = repo.getForwardingConfig()
        val destination = config.destinationLabel()
        val text = when {
            license !is LicenseSessionState.ActiveUser ->
                getString(R.string.service_notification_locked)
            !config.isForwardingEnabled || !config.isReadyToForward ->
                getString(R.string.service_notification_text_paused)
            config.isNotificationSourceReady && !config.isSmsSourceReady && config.notificationCaptureAll ->
                getString(R.string.service_notification_text_notif_all, destination)
            config.isNotificationSourceReady && !config.isSmsSourceReady ->
                getString(R.string.service_notification_text_notif, config.effectiveNotificationPackages().size, destination)
            config.matchMode == SectionMatchMode.ALL_SMS ->
                getString(R.string.service_notification_text_all, destination)
            else ->
                getString(
                    R.string.service_notification_text_section,
                    config.sectionName,
                    destination
                )
        }
        if (text == lastNotifiedText) return
        lastNotifiedText = text
        val mgr = getSystemService(NotificationManager::class.java)
        runCatching {
            mgr?.notify(NOTIFICATION_ID, buildNotification(getString(R.string.service_notification_title), text))
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingOpen)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun stopSelfCleanly() {
        explicitStop = true
        forwardingActiveOnLastCheck = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        FrameworkCallbackGuard.guard {
            if (!explicitStop && !explicitStopRequested && forwardingActiveOnLastCheck) {
                KeepAliveAlarmReceiver.scheduleSoon(applicationContext, TASK_REMOVED_RESTART_DELAY_MS)
                SmsWatchdogJobService.schedule(applicationContext)
                NotificationRelayService.rebindIfNeeded(applicationContext)
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // Teardown is system-dispatched too: one failing unregister must not skip the rest of the
        // cleanup, and must not stop super.onDestroy() from running.
        FrameworkCallbackGuard.guard {
            _isRunning.value = false
            val shouldRecover = !explicitStop && !explicitStopRequested && forwardingActiveOnLastCheck
            unregisterSmsInboxObserver()
            unregisterNetworkCallback()
            smsObserverJob?.cancel()
            networkWakeJob?.cancel()
            retryLoopJob?.cancel()
            moneyBotJob?.cancel()
            moneyBotScope.cancel()
            serviceScope.cancel()
            if (shouldRecover) {
                KeepAliveAlarmReceiver.scheduleSoon(applicationContext, DESTROY_RESTART_DELAY_MS)
                SmsWatchdogJobService.schedule(applicationContext)
                NotificationRelayService.rebindIfNeeded(applicationContext)
            }
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.action.HISN_STOP_SERVICE"
        @Volatile private var activePollers: MoneyBotPollers? = null
        @Volatile private var explicitStopRequested = false
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
        private const val NOTIFICATION_ID = 4401
        private const val LOOP_INTERVAL_MS = 15_000L
        private const val IDLE_LOOP_INTERVAL_MS = 5L * 60L * 1000L
        private const val TASK_REMOVED_RESTART_DELAY_MS = 3_000L
        private const val DESTROY_RESTART_DELAY_MS = 5_000L
        private const val NETWORK_SETTLE_DELAY_MS = 800L
        private const val SMS_OBSERVER_DEBOUNCE_MS = 150L
        private const val PRUNE_INTERVAL_MS = 60L * 60L * 1000L
        private const val INBOX_CATCH_UP_INTERVAL_MS = 5L * 60L * 1000L
        private const val HEALTH_CHECK_INTERVAL_MS = 60_000L
        private const val MONEY_BOT_SYNC_MS = 30_000L

        /**
         * Backs off to 5 minutes when the queue is empty and the listener is healthy (< 24
         * wakeups/hour), and runs at 15s when messages are queued or the listener needs recovery.
         */
        internal fun nextLoopDelayMs(queuedCount: Int, listenerNeedsRecovery: Boolean = false): Long =
            if (queuedCount > 0 || listenerNeedsRecovery) LOOP_INTERVAL_MS else IDLE_LOOP_INTERVAL_MS

        fun startOrKick(context: Context): Boolean {
            explicitStopRequested = false
            val intent = Intent(context, SmsForwardService::class.java)
            return runCatching {
                KeepAliveAlarmReceiver.schedule(context)
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            explicitStopRequested = true
            KeepAliveAlarmReceiver.cancel(context)
            runCatching {
                context.stopService(Intent(context, SmsForwardService::class.java))
            }
        }
    }
}
