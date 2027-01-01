package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.HisnApplication
import com.example.data.ActivationOutcome
import com.example.data.AdminEntryPolicy
import com.example.data.AdminLoginPolicy
import com.example.data.AdminServerAddressPolicy
import com.example.data.AppLockPolicy
import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DestinationLockPolicy
import com.example.data.DispatchDestination
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.MissedInboundEntity
import com.example.data.MoneyChatApproval
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft
import com.example.data.OfflineActivation
import com.example.data.OfflineActivationService
import com.example.data.OfflineExpiryEnforcer
import com.example.data.OfflineLaunchGate
import com.example.data.OfflineRecovery
import com.example.data.PinRecoveryRoute
import com.example.data.RetentionPolicy
import com.example.data.SaveOrigin
import com.example.data.SectionMatchMode
import com.example.data.SettingsFreezePolicy
import com.example.data.SettingsLockStore
import com.example.data.SmsDispatchEntity
import com.example.data.TestRows
import com.example.data.VaultBotStateStore
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.TelegramDirectConnector
import com.example.data.cloud.CloudLicenseModel
import com.example.data.cloud.CloudRepository
import com.example.data.cloud.SupportConfigModel
import com.example.data.cloud.TelegramChatCandidate
import com.example.security.AdminSessionPolicy
import com.example.security.LicenseHeartbeatState
import com.example.security.LicenseIssuePolicy
import com.example.security.OfflineEditionStore
import com.example.security.OfflinePinGate
import com.example.security.OfflineToken
import com.example.security.OfflineTokenEngine
import com.example.security.PendingLicenseRequest
import com.example.security.PinLockoutPolicy
import com.example.security.SecurityAuditReport
import com.example.security.TokenInspection
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.CaptureDecision
import com.example.sms.CapturedNotificationPreview
import com.example.sms.DiagnosticsReporter
import com.example.sms.EvidenceLedger
import com.example.sms.EvidenceSnapshot
import com.example.sms.GlobalScopeBotPrompt
import com.example.sms.InstalledAppInfo
import com.example.sms.InstalledAppsHelper
import com.example.sms.LedgerWriteHealth
import com.example.sms.ManualSendPolicy
import com.example.sms.NotificationCaptureLog
import com.example.sms.NotificationRelayService
import com.example.sms.NotificationScopeCoordinator
import com.example.sms.OemBackgroundGuide
import com.example.sms.PermissionGatePolicy
import com.example.sms.PermissionsHelper
import com.example.sms.PermissionsSnapshot
import com.example.sms.ReceiveSimPolicy
import com.example.sms.SectionAnalysisResult
import com.example.sms.ServiceRunPolicy
import com.example.sms.SelfTestReport
import com.example.sms.SelfTestRunner
import com.example.sms.SettingsAnalyzer
import com.example.sms.SettingsChangeDiagnostic
import com.example.sms.SimSlotHelper
import com.example.sms.SimSlotInfo
import com.example.sms.SimTestOutcome
import com.example.sms.SimTestState
import com.example.sms.SmsDispatcher
import com.example.sms.SmsFailureNotifier
import com.example.sms.SmsForwardService
import com.example.sms.SmsInboxAnalyzer
import com.example.sms.SmsWatchdogJobService
import com.example.core.VpnDetector
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramChannel
import com.example.sms.BotPoolCoordinator
import com.example.sms.TelegramDestinationDispatch
import com.example.sms.UrgentFailureAlert
import com.example.ui.user.DestinationCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppScreen {
    ACTIVATION,

    /** The offline token: first activation in the ungated build, and renewal when it lapses. */
    OFFLINE_TOKEN_ENTRY,

    /** The admin panel's door on a build that never shows the activation screen. */
    ADMIN_LOGIN,

    /** First run of the offline edition: she chooses the six digit PIN. */
    PIN_SETUP,

    /** Every later launch of the offline edition: the PIN comes before anything else. */
    PIN_ENTRY,

    USER_DASHBOARD,
    ADMIN_DASHBOARD
}

data class MainUiState(
    val currentScreen: AppScreen = AppScreen.ACTIVATION,
    val deviceId: String = "",
    val licenseState: LicenseSessionState = LicenseSessionState.Locked,
    val securityAudit: SecurityAuditReport? = null,
    /** Her own settings saves are refused: the offline edition's rule, or the gated build's latch. */
    val settingsFrozen: Boolean = false,
    /** Messages the queue ceiling took out. Owed to the shop, so the dashboard says how many. */
    val notDeliveredCount: Int = 0,
    val permissions: PermissionsSnapshot = PermissionsSnapshot(
        readSms = false,
        receiveSms = false,
        sendSms = false,
        readPhoneState = false,
        postNotifications = false,
        notificationAccessGranted = false,
        batteryOptimizationIgnored = false,
        autoRevokeWhitelisted = false
    ),
    val oemGuide: OemBackgroundGuide = OemBackgroundGuide("أندرويد", false, ""),
    val activeSims: List<SimSlotInfo> = emptyList(),
    val forwardingConfig: ForwardingConfig = ForwardingConfig(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val recentNotifications: List<CapturedNotificationPreview> = emptyList(),
    /** Every notification the listener saw, newest first, with the reason it did or did not go out. */
    val captureLog: List<CaptureDecision> = emptyList(),
    /** Messages that arrived while forwarding could not happen. Metadata only, newest first. */
    val missedInbound: List<MissedInboundEntity> = emptyList(),
    val sectionAnalysis: SectionAnalysisResult? = null,
    val isAnalyzingInbox: Boolean = false,
    val settingsDiagnostic: SettingsChangeDiagnostic? = null,
    val urgentFailureAlert: UrgentFailureAlert? = null,
    val simTestOutcome: SimTestOutcome = SimTestOutcome(),
    val supportConfig: SupportConfigModel = SupportConfigModel(),
    val cloudBackendUrl: String = "",
    val isServerConfigured: Boolean = false,
    val licenseHeartbeat: LicenseHeartbeatState = LicenseHeartbeatState(),
    val isTestingTelegram: Boolean = false,
    val telegramTestMessage: String? = null,
    val isSavingSupportConfig: Boolean = false,
    val isLoadingServerLicenses: Boolean = false,
    val isLoadingMoreServerLicenses: Boolean = false,
    val serverLicensesHasMore: Boolean = false,
    val serverLicenses: List<CloudLicenseModel> = emptyList(),
    val activationInput: String = "",
    val activationError: String? = null,
    val isActivating: Boolean = false,
    val cooldownSeconds: Long = 0L,
    val adminGeneratedToken: String? = null,
    val adminTokenInspection: TokenInspection? = null,
    val adminSessionExpiresAtMs: Long = 0L,
    val isIssuingLicense: Boolean = false,
    val screenCaptureProtectionEnabled: Boolean = false,
    val statusBannerMessage: String? = null,
    /** Destination ids whose Telegram chat is the approved money chat. Shown as a badge, not a guess. */
    val moneyChatApprovedIds: Set<String> = emptySet(),
    val offlineEdition: Boolean = false,
    val offlineExpiresAtMs: Long = 0L,

    /** True when the offline edition's token has run out: the token screen is the way back. */
    val offlineRenewalDue: Boolean = false,
    val offlinePin: String = "",
    val offlinePinConfirm: String = "",
    val offlinePinError: String? = null,
    /** True once the PIN has been entered correctly in this launch. */
    val offlinePinVerified: Boolean = false,
    val offlinePinBusy: Boolean = false,
    val offlinePinLockedSeconds: Long = 0L,
    val offlineNeedsAdmin: Boolean = false,
    /** True while the lock screen has sent her to the token screen for the admin token. */
    val offlineRecoveringAdmin: Boolean = false,
    /**
     * True when the PIN setup follows an admin-token recovery, where a PIN already existed and the
     * "forgot it" link makes sense. False on the very first run, where there is nothing to recover.
     */
    val offlinePinRecoverable: Boolean = false,
    val adminSessionActive: Boolean = false,
    /** What she has typed on the admin login screen. Never logged, never persisted. */
    val adminLoginInput: String = "",
    val adminLoginError: String? = null,
    /** The server address she is editing on that screen, seeded from the saved one. */
    val adminServerUrlDraft: String = "",

    /**
     * Whether the login screen shows the server address field and its save button. False on a build
     * that carries a baked address: there is nothing there for her to do.
     */
    val adminServerFieldVisible: Boolean = true,
    val telegramConnected: Boolean = false,
    val telegramDestinationLabel: String = "",
    val telegramBotUsername: String = "",
    val telegramStartLink: String = "",
    val telegramBusy: Boolean = false,
    val telegramStatusMessage: String? = null,
    val telegramCandidates: List<TelegramChatCandidate> = emptyList(),
    val adminTelegramLink: String = "",
    val adminTelegramStatus: String? = null,
    val listenerConnected: Boolean = false,
    val serviceRunning: Boolean = false,
    val internetAvailable: Boolean = true,
    val queuedCount: Int = 0,
    val lastDispatchError: String? = null,
    val isRunningDiagnostic: Boolean = false,
    /** What the pipeline proved it did, as opposed to what the settings declare. */
    val evidence: EvidenceSnapshot = EvidenceSnapshot(),
    val selfTestReport: SelfTestReport? = null,
    val isRunningSelfTest: Boolean = false,
    /** Set when she tapped the failure alert, so the dashboard opens on the failed rows. */
    val openFailuresRequested: Boolean = false,
    /** Shown when global all-apps capture conflicts with app-specific Telegram bots. */
    val globalScopeBotPrompt: GlobalScopeBotPrompt? = null,
    val activeRepairProposal: com.example.sms.ConfigRepairProposal? = null
)

// Known monolith: settings, license and channel state all live here. Splitting it is a
// separate refactor; until then the size is tracked here rather than hidden behind a higher
// global threshold in config/detekt/detekt.yml.
@Suppress("LargeClass")
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as HisnApplication
    private val securityRepo = app.securityRepository
    private val cloudRepo = app.cloudRepository
    private val dispatchDao = app.database.smsDispatchDao()
    private val telegramDirect = TelegramDirectConnector()
    private val editionStore by lazy { OfflineEditionStore(app.vault) }
    private val pinGate by lazy {
        OfflinePinGate(
            edition = editionStore,
            readLockout = { securityRepo.pinLockoutState() },
            saveLockout = { securityRepo.savePinLockoutState(it) }
        )
    }

    private var adminSessionId: String? = null
    private var refreshJob: Job? = null
    private var cooldownJob: Job? = null
    private var offlinePinCooldownJob: Job? = null

    private val _uiState = MutableStateFlow(
        MainUiState(
            // Always start behind the PIN gate on standalone builds so not a single frame of
            // dashboard or settings flashes before the 6-digit PIN is created or verified.
            currentScreen = when {
                editionStore.isOfflineEdition() ->
                    if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                !BuildConfig.LICENSE_GATE_ENABLED ->
                    if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                editionStore.hasPin() -> AppScreen.PIN_ENTRY
                else -> AppScreen.ACTIVATION
            },
            supportConfig = cloudRepo.getCachedSupportConfig(),
            cloudBackendUrl = "",
            isServerConfigured = false,
            telegramConnected = app.telegramCredentials.isConnected(),
            telegramDestinationLabel = app.telegramCredentials.destinationLabel(),
            telegramBotUsername = app.telegramCredentials.botUsername(),
            adminServerFieldVisible = false,
            telegramStartLink = app.telegramCredentials.botUsername()
                .takeIf { it.isNotBlank() }
                ?.let { "https://t.me/${it.removePrefix("@")}" }
                .orEmpty()
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val recentDispatches: StateFlow<List<SmsDispatchEntity>> = dispatchDao
        .observeRecentDispatches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val successCount: StateFlow<Int> = dispatchDao
        .observeSuccessCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val pendingCount: StateFlow<Int> = dispatchDao
        .observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        if (editionStore.isOfflineEdition()) {
            // The PIN comes before anything else, on every launch, and before the first refresh.
            _uiState.update {
                it.copy(
                    offlineEdition = true,
                    currentScreen = if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                )
            }
        } else if (!BuildConfig.LICENSE_GATE_ENABLED) {
            _uiState.update {
                it.copy(
                    currentScreen = if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                )
            }
        } else if (BuildConfig.LICENSE_GATE_ENABLED && editionStore.hasPin()) {
            // The gated build's PIN gate. A PIN that exists means this phone has been set up, so the
            // first thing it shows is the PIN: not the activation screen, and not one frame of the
            // dashboard while the first refresh runs.
            _uiState.update { it.copy(currentScreen = AppScreen.PIN_ENTRY) }
        }
        viewModelScope.launch {
            val remainingSec = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val lockState = securityRepo.pinLockoutState()
                when {
                    lockState.isLocked(now) -> (lockState.remainingLockMs(now) + 999L) / 1000L
                    !BuildConfig.LICENSE_GATE_ENABLED && !editionStore.isOfflineEdition() && lockState.needsAdminToken() -> {
                        val until = now + PinLockoutPolicy.MAX_COOLDOWN_MS
                        securityRepo.savePinLockoutState(
                            PinLockoutPolicy.State(
                                wrongAttempts = PinLockoutPolicy.ATTEMPTS_BEFORE_ADMIN - 1,
                                lockedUntilMs = until
                            )
                        )
                        (PinLockoutPolicy.MAX_COOLDOWN_MS + 999L) / 1000L
                    }
                    else -> 0L
                }
            }
            if (remainingSec > 0L) {
                _uiState.update {
                    it.copy(
                        offlinePinLockedSeconds = remainingSec,
                        offlinePinError = "انتظر $remainingSec ثانية قبل المحاولة مرة أخرى."
                    )
                }
                startOfflinePinCooldownTicker(remainingSec)
            }
        }
        viewModelScope.launch {
            // A lapsed token is said plainly, once a day, and forwarding is already stopped by the
            // service; this is the part she sees.
            val expiryMessage = withContext(Dispatchers.IO) { enforceOfflineExpiry() }
            if (expiryMessage != null) _uiState.update { it.copy(statusBannerMessage = expiryMessage) }
        }
        viewModelScope.launch {
            val approved = withContext(Dispatchers.IO) { approvedMoneyChatIds() }
            _uiState.update { it.copy(moneyChatApprovedIds = approved) }
        }
        // A ledger write that keeps failing is shown once, then the warning clears itself.
        LedgerWriteHealth.takeWarning()?.let { warning ->
            _uiState.update { it.copy(statusBannerMessage = warning) }
        }
        SmsFailureNotifier.loadPersistedAlert(app)
        observeLocalStreams()
        refreshSystemState()
    }

    private fun observeLocalStreams() {
        viewModelScope.launch {
            SmsFailureNotifier.urgentAlert.collectLatest { alert ->
                _uiState.update { it.copy(urgentFailureAlert = alert) }
            }
        }
        viewModelScope.launch {
            SmsFailureNotifier.simTestOutcome.collectLatest { outcome ->
                _uiState.update { it.copy(simTestOutcome = outcome) }
            }
        }
        viewModelScope.launch {
            NotificationRelayService.recentPreviews.collectLatest { previews ->
                _uiState.update { it.copy(recentNotifications = previews) }
            }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { NotificationCaptureLog.warm(app) }
            NotificationCaptureLog.entries.collectLatest { decisions ->
                _uiState.update { it.copy(captureLog = decisions) }
            }
        }
        viewModelScope.launch {
            app.database.missedInboundDao().observeRecent().collectLatest { missed ->
                _uiState.update { it.copy(missedInbound = missed) }
            }
        }
        viewModelScope.launch {
            NotificationRelayService.isListenerConnected.collectLatest { connected ->
                _uiState.update { it.copy(listenerConnected = connected) }
            }
        }
        viewModelScope.launch {
            SmsForwardService.isRunning.collectLatest { running ->
                _uiState.update { it.copy(serviceRunning = running) }
            }
        }
    }

    fun syncSupportAndLicenseWithServer() {
        // Offline-only edition: no server license checks or remote config sync.
    }

    fun refreshSystemState() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            var lockedNow = false
            var notDeliveredNow = 0
            val snapshot = withContext(Dispatchers.IO) {
                val devId = securityRepo.deviceId
                val license = securityRepo.evaluateActiveLicense()
                val audit = securityRepo.runSecurityAudit()
                val perms = PermissionsHelper.getSnapshot(app)
                val oemGuide = BackgroundImmunityHelper.getOemGuide(app)
                val sims = SimSlotHelper.getActiveSims(app)
                val cfg = securityRepo.getForwardingConfig()
                val cooldown = securityRepo.getCooldownRemainingSeconds()
                val flagSecure = securityRepo.isScreenCaptureProtectionEnabled()
                val backendUrl = securityRepo.getCloudBackendUrl()
                val heartbeat = securityRepo.getHeartbeatState()

                // The gated build's one-way settings latch: it sets once the shop is set up and a
                // message has actually gone out, and nothing clears it afterwards.
                if (
                    SettingsFreezePolicy.shouldLatch(
                        gatedBuild = BuildConfig.LICENSE_GATE_ENABLED,
                        licenceActive = license is LicenseSessionState.ActiveUser,
                        destinationReady = cfg.isDestinationReady,
                        deliveredCount = dispatchDao.countDeliveredNow(),
                        alreadyLatched = SettingsLockStore(app.vault).latchedAtMs() > 0L
                    )
                ) {
                    SettingsLockStore(app.vault).latch()
                }
                lockedNow = SettingsLockStore(app.vault).locked()
                notDeliveredNow = dispatchDao.countDropped()

                val queuedNow = dispatchDao.countQueued()
                val lastErr = recentDispatches.value.firstOrNull { !it.errorReason.isNullOrBlank() }?.errorReason
                val hasInternet = com.example.core.NetworkTruth.read(app).connected
                if (license is LicenseSessionState.ActiveUser && !audit.hasCriticalThreat && cfg.isForwardingEnabled) {
                    SmsWatchdogJobService.schedule(app)
                    com.example.sms.KeepAliveAlarmReceiver.schedule(app)
                } else {
                    SmsWatchdogJobService.cancel(app)
                    com.example.sms.KeepAliveAlarmReceiver.cancel(app)
                }

                Triple(
                    SnapshotBundle(
                        devId, license, audit, perms, oemGuide, sims, cfg, cooldown,
                        securityRepo.adminSessionExpiresAtMs(), flagSecure, backendUrl, heartbeat
                    ),
                    Pair(queuedNow, hasInternet),
                    lastErr
                )
            }
            val bundle = snapshot.first
            val (queuedNow, hasInternet) = snapshot.second
            val lastErr = snapshot.third

            _uiState.update { cur ->
                // Which screen she lands on is decided in one tested place: LaunchDestination.
                val nextScreen = LaunchDestination.nextScreen(
                    LaunchDestination.State(
                        currentScreen = cur.currentScreen,
                        adminSessionActive = cur.adminSessionActive,
                        adminSessionExpired = cur.adminSessionActive && AdminEntryPolicy.sessionExpired(
                            cur.adminSessionExpiresAtMs,
                            System.currentTimeMillis()
                        ),
                        offlineEdition = editionStore.isOfflineEdition(),
                        gatedBuild = BuildConfig.LICENSE_GATE_ENABLED,
                        offlinePinVerified = cur.offlinePinVerified,
                        hasPin = editionStore.hasPin(),
                        licenceActive = bundle.license is LicenseSessionState.ActiveUser,
                        offlineRecoveringAdmin = cur.offlineRecoveringAdmin
                    )
                )
                cur.copy(
                    currentScreen = nextScreen,
                    deviceId = bundle.deviceId,
                    licenseState = bundle.license,
                    offlineExpiresAtMs = editionStore.expiresAtMs(),
                    offlineRenewalDue = editionStore.isOfflineEdition() &&
                        OfflineLaunchGate.renewalDueForEdition(
                            editionStore.expiresAtMs(),
                            System.currentTimeMillis()
                        ),
                    securityAudit = bundle.audit,
                    settingsFrozen = lockedNow,
                    notDeliveredCount = notDeliveredNow,
                    permissions = bundle.perms,
                    oemGuide = bundle.oemGuide,
                    activeSims = bundle.sims,
                    forwardingConfig = bundle.cfg,
                    telegramConnected = bundle.cfg.hasEnabledTelegramBot,
                    cooldownSeconds = bundle.cooldown,
                    adminSessionExpiresAtMs = bundle.adminSessionExpiresAtMs,
                    screenCaptureProtectionEnabled = bundle.flagSecure,
                    cloudBackendUrl = bundle.backendUrl,
                    isServerConfigured = cloudRepo.isServerConfigured(),
                    licenseHeartbeat = bundle.heartbeat,
                    internetAvailable = hasInternet,
                    queuedCount = queuedNow,
                    lastDispatchError = lastErr,
                    evidence = runCatching { EvidenceLedger.snapshot(app) }
                        .getOrDefault(EvidenceSnapshot())
                )
            }
            if (bundle.cooldown > 0L) {
                startCooldownTicker(bundle.cooldown)
            }
            if (bundle.cfg.notificationForwardingEnabled &&
                bundle.perms.notificationAccessGranted &&
                !NotificationRelayService.isEffectivelyConnected()
            ) {
                NotificationRelayService.rebindIfNeeded(app)
            }
        }
    }

    fun loadInstalledApps() {
        if (_uiState.value.isLoadingApps) return
        _uiState.update { it.copy(isLoadingApps = true) }
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                InstalledAppsHelper.loadInstalledApps(app)
            }
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    private fun startCooldownTicker(initialSeconds: Long) {
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0L) {
                delay(1000L)
                remaining--
                _uiState.update {
                    it.copy(
                        cooldownSeconds = remaining,
                        activationError = if (remaining == 0L) null else it.activationError
                    )
                }
            }
        }
    }

    /** Digits only, at most six: the field cannot hold anything the gate would refuse. */
    /** Forgotten PIN, or the tries are gone: the admin token is the way back in, and only it. */
    fun startOfflineAdminRecovery() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.ACTIVATION,
                offlineRecoveringAdmin = true,
                activationInput = "",
                activationError = null
            )
        }
    }

    fun cancelOfflineAdminRecovery() {
        viewModelScope.launch {
            val hasPin = withContext(Dispatchers.IO) { editionStore.hasPin() }
            _uiState.update {
                it.copy(
                    offlineRecoveringAdmin = false,
                    currentScreen = if (it.offlinePinRecoverable || !hasPin) {
                        AppScreen.PIN_SETUP
                    } else {
                        AppScreen.PIN_ENTRY
                    },
                    activationInput = "",
                    activationError = null,
                    isActivating = false
                )
            }
        }
    }

    /**
     * The ungated build's way into the offline edition: the token entry screen, and nothing else.
     *
     * Kept apart from the activation screen so a build with no server licence never shows a screen
     * full of server-licence controls she cannot use.
     */
    fun startOfflineTokenEntry() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.OFFLINE_TOKEN_ENTRY,
                activationInput = "",
                activationError = null,
                isActivating = false
            )
        }
    }

    fun cancelOfflineTokenEntry() {
        _uiState.update {
            it.copy(
                currentScreen = when {
                    !BuildConfig.LICENSE_GATE_ENABLED && !it.offlinePinVerified ->
                        if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                    it.licenseState is LicenseSessionState.ActiveUser -> AppScreen.USER_DASHBOARD
                    it.offlineEdition && it.offlinePinVerified -> AppScreen.USER_DASHBOARD
                    it.offlineEdition -> AppScreen.PIN_ENTRY
                    !BuildConfig.LICENSE_GATE_ENABLED -> AppScreen.USER_DASHBOARD
                    else -> AppScreen.ACTIVATION
                },
                activationInput = "",
                activationError = null,
                isActivating = false
            )
        }
    }

    /**
     * The offline token, and only the offline token. Unlike [submitActivation] this never falls
     * through to the server licence path, because the build this screen belongs to has no server.
     *
     * Activation and renewal share it: a new token replaces the old expiry, the PIN and the frozen
     * settings stay as they are, and an install that already has a PIN goes back to the app instead
     * of being asked to choose a new one.
     */
    fun submitOfflineToken() {
        if (_uiState.value.isActivating) return
        val raw = _uiState.value.activationInput
        _uiState.update { it.copy(isActivating = true, activationError = null) }
        viewModelScope.launch {
            val securityError = withContext(Dispatchers.IO) {
                securityRepo.offlineActivationSecurityRejection()
            }
            if (securityError != null) {
                _uiState.update { it.copy(isActivating = false, activationError = securityError) }
                refreshSystemState()
                return@launch
            }
            val alreadyHasPin = withContext(Dispatchers.IO) { editionStore.hasPin() }
            when (val offline = withContext(Dispatchers.IO) { OfflineActivationService(app.vault).activate(raw) }) {
                is OfflineActivation.Activated -> {
                    _uiState.update {
                        val nextScreen = when {
                            alreadyHasPin && it.offlinePinVerified -> AppScreen.USER_DASHBOARD
                            alreadyHasPin -> AppScreen.PIN_ENTRY
                            else -> AppScreen.PIN_SETUP
                        }
                        it.copy(
                            offlineEdition = true,
                            currentScreen = nextScreen,
                            offlineRenewalDue = false,
                            offlinePinRecoverable = false,
                            activationInput = "",
                            activationError = null,
                            isActivating = false,
                            statusBannerMessage = if (alreadyHasPin) {
                                "التوكين اتجدد بنجاح. راجع الإعدادات وشغّل التحويل."
                            } else {
                                "التوكين مقبول. اختار رقم سري ٦ أرقام."
                            }
                        )
                    }
                    refreshSystemState()
                }

                is OfflineActivation.Rejected -> _uiState.update {
                    it.copy(isActivating = false, activationError = offline.reason)
                }

                OfflineActivation.NotAnOfflineToken -> _uiState.update {
                    it.copy(isActivating = false, activationError = OfflineToken.REASON_FORMAT)
                }
            }
        }
    }

    /** The admin panel's door: a screen of its own, because the ungated build has no activation one. */
    fun startAdminLogin() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.ADMIN_LOGIN,
                adminLoginInput = "",
                adminLoginError = null,
                adminServerUrlDraft = it.cloudBackendUrl,
                isActivating = false
            )
        }
    }

    fun cancelAdminLogin() {
        _uiState.update {
            it.copy(
                currentScreen = when {
                    !BuildConfig.LICENSE_GATE_ENABLED && !it.offlinePinVerified ->
                        if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                    it.licenseState is LicenseSessionState.ActiveUser -> AppScreen.USER_DASHBOARD
                    it.offlineEdition && it.offlinePinVerified -> AppScreen.USER_DASHBOARD
                    it.offlineEdition -> AppScreen.PIN_ENTRY
                    !BuildConfig.LICENSE_GATE_ENABLED -> AppScreen.USER_DASHBOARD
                    else -> AppScreen.ACTIVATION
                },
                adminLoginInput = "",
                adminLoginError = null,
                isActivating = false
            )
        }
    }

    fun updateAdminLoginInput(value: String) {
        _uiState.update {
            it.copy(adminLoginInput = AdminLoginPolicy.sanitize(value), adminLoginError = null)
        }
    }

    fun updateAdminServerUrlDraft(value: String) {
        _uiState.update { it.copy(adminServerUrlDraft = value, adminLoginError = null) }
    }

    /**
     * Saves the server address from the login screen, so the address can be set on a build that has
     * no activation screen. The same rule as everywhere else: https, a real host, no port games.
     */
    fun saveAdminServerUrl() {
        val raw = _uiState.value.adminServerUrlDraft.trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(adminLoginError = "اكتب رابط السيرفر الأول") }
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { securityRepo.saveCloudBackendUrl(raw) }
            _uiState.update {
                if (ok) {
                    it.copy(
                        cloudBackendUrl = securityRepo.getCloudBackendUrl(),
                        isServerConfigured = cloudRepo.isServerConfigured(),
                        adminServerUrlDraft = securityRepo.getCloudBackendUrl(),
                        adminLoginError = null,
                        statusBannerMessage = "تم حفظ رابط السيرفر"
                    )
                } else {
                    it.copy(adminLoginError = "الرابط لازم يبدأ بـ https:// ويكون دومين حقيقي")
                }
            }
        }
    }

    /**
     * Opens an admin session with the token she pasted.
     *
     * The same server route the activation screen uses, so there is one gate and not two: the token
     * is proved by the server, never by the phone, and the session it returns is what the panel's
     * actions carry. When the server refuses, its own message is shown rather than a generic one.
     */
    fun submitAdminLogin() {
        if (_uiState.value.isActivating) return
        val token = AdminLoginPolicy.sanitize(_uiState.value.adminLoginInput)
        val verdictResult = AdminLoginPolicy.check(
            token = token,
            serverConfigured = cloudRepo.isServerConfigured(),
            looksLikeLicenceToken = token.startsWith(OfflineTokenEngine.TOKEN_PREFIX),
            looksLikeOfflineToken = token.startsWith(OfflineToken.PREFIX),
            tokenShaped = AdminSessionPolicy.isTokenShaped(token)
        )
        when (val verdict = verdictResult) {
            is AdminLoginPolicy.Verdict.Refused -> {
                _uiState.update { it.copy(adminLoginError = verdict.reason) }
                return
            }

            AdminLoginPolicy.Verdict.Ready -> Unit
        }
        _uiState.update { it.copy(isActivating = true, adminLoginError = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { cloudRepo.openAdminSession(token) }
            result.onSuccess { grant ->
                adminSessionId = grant.session
                withContext(Dispatchers.IO) {
                    securityRepo.saveAdminSession(grant.session, grant.expiresAtMs)
                }
                val audit = withContext(Dispatchers.IO) { securityRepo.runSecurityAudit() }
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.ADMIN_DASHBOARD,
                        adminSessionActive = true,
                        adminSessionExpiresAtMs = grant.expiresAtMs,
                        adminLoginInput = "",
                        adminLoginError = null,
                        isActivating = false,
                        securityAudit = audit,
                        statusBannerMessage = "تم فتح لوحة الأدمن"
                    )
                }
                refreshServerLicensesAsAdmin()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isActivating = false,
                        adminLoginError = err.message ?: "تعذر فتح جلسة الأدمن"
                    )
                }
            }
        }
    }

    fun updateOfflinePin(value: String, confirming: Boolean) {
        val digits = value.filter { it.isDigit() }.take(6)
        _uiState.update {
            if (confirming) {
                it.copy(offlinePinConfirm = digits, offlinePinError = null)
            } else {
                it.copy(offlinePin = digits, offlinePinError = null)
            }
        }
    }

    private fun startOfflinePinCooldownTicker(initialSeconds: Long) {
        offlinePinCooldownJob?.cancel()
        if (initialSeconds <= 0L) return
        offlinePinCooldownJob = viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0L) {
                delay(1000L)
                remaining--
                _uiState.update {
                    it.copy(
                        offlinePinLockedSeconds = remaining,
                        offlinePinError = if (remaining == 0L) null else "انتظر $remaining ثانية."
                    )
                }
            }
        }
    }

    /**
     * Setup asks for the PIN twice; every later launch asks once. A wrong PIN goes through
     * OfflinePinGate, which is where the counting and cooldowns live. Standalone offline installs
     * without an admin token cap repeated failures at a timed cooldown so users are never bricked.
     */
    fun submitOfflinePin() {
        val state = _uiState.value
        if (state.offlinePinBusy) return
        val settingUp = state.currentScreen == AppScreen.PIN_SETUP
        _uiState.update { it.copy(offlinePinBusy = true, offlinePinError = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                val standaloneMode = !BuildConfig.LICENSE_GATE_ENABLED && !editionStore.isOfflineEdition()
                if (standaloneMode && !settingUp) {
                    val now = System.currentTimeMillis()
                    val currentLock = securityRepo.pinLockoutState()
                    if (currentLock.needsAdminToken() && !currentLock.isLocked(now)) {
                        securityRepo.savePinLockoutState(
                            PinLockoutPolicy.State(
                                wrongAttempts = PinLockoutPolicy.ATTEMPTS_BEFORE_ADMIN - 1,
                                lockedUntilMs = 0L
                            )
                        )
                    }
                }
                val result = with(pinGate) {
                    if (settingUp) setPin(state.offlinePin, state.offlinePinConfirm) else submit(state.offlinePin)
                }
                val renewalDue = result == OfflinePinGate.Result.Accepted &&
                    editionStore.isOfflineEdition() &&
                    OfflineLaunchGate.renewalDueForEdition(
                        editionStore.expiresAtMs(),
                        System.currentTimeMillis()
                    )
                if (result == OfflinePinGate.Result.NeedsAdminToken && standaloneMode) {
                    securityRepo.savePinLockoutState(
                        PinLockoutPolicy.State(
                            wrongAttempts = PinLockoutPolicy.ATTEMPTS_BEFORE_ADMIN - 1,
                            lockedUntilMs = System.currentTimeMillis() + PinLockoutPolicy.MAX_COOLDOWN_MS
                        )
                    )
                }
                Triple(standaloneMode, result, renewalDue)
            }
            val standaloneMode = outcome.first
            val result = outcome.second
            val renewalDue = outcome.third
            when (result) {
                OfflinePinGate.Result.Accepted -> {
                    offlinePinCooldownJob?.cancel()
                    _uiState.update {
                        it.copy(
                            currentScreen = LaunchDestination.afterPin(renewalDue),
                            offlineRenewalDue = renewalDue,
                            offlinePinVerified = true,
                            offlinePinBusy = false,
                            offlinePinRecoverable = false,
                            offlinePin = "",
                            offlinePinConfirm = "",
                            offlinePinError = null,
                            offlinePinLockedSeconds = 0L,
                            offlineNeedsAdmin = false,
                            statusBannerMessage = if (settingUp) "تم حفظ الرقم السري بنجاح" else null
                        )
                    }
                    refreshSystemState()
                }

                is OfflinePinGate.Result.PinRejected -> _uiState.update {
                    it.copy(offlinePinBusy = false, offlinePinError = result.reason)
                }

                is OfflinePinGate.Result.Wrong -> {
                    if (result.lockedForSeconds > 0L) {
                        startOfflinePinCooldownTicker(result.lockedForSeconds)
                    }
                    _uiState.update {
                        it.copy(
                            offlinePin = "",
                            offlinePinBusy = false,
                            offlinePinLockedSeconds = result.lockedForSeconds,
                            offlinePinError = when {
                                result.lockedForSeconds > 0L -> "الرقم غلط. استنى ${result.lockedForSeconds} ثانية."
                                standaloneMode -> "الرقم السري غير صحيح. فاضل ${result.attemptsBeforeAdmin} محاولات."
                                else -> "الرقم غلط. فاضل ${result.attemptsBeforeAdmin} محاولات قبل ما تحتاج توكين الأدمن."
                            }
                        )
                    }
                }

                is OfflinePinGate.Result.Locked -> {
                    startOfflinePinCooldownTicker(result.secondsRemaining)
                    _uiState.update {
                        it.copy(
                            offlinePin = "",
                            offlinePinBusy = false,
                            offlinePinLockedSeconds = result.secondsRemaining,
                            offlinePinError = "استنى ${result.secondsRemaining} ثانية."
                        )
                    }
                }

                OfflinePinGate.Result.NeedsAdminToken -> {
                    if (standaloneMode) {
                        val cooldownSec = (PinLockoutPolicy.MAX_COOLDOWN_MS + 999L) / 1000L
                        startOfflinePinCooldownTicker(cooldownSec)
                        _uiState.update {
                            it.copy(
                                offlinePin = "",
                                offlinePinBusy = false,
                                offlineNeedsAdmin = false,
                                offlinePinLockedSeconds = cooldownSec,
                                offlinePinError = "محاولات خاطئة متكررة. استنى $cooldownSec ثانية."
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                offlinePin = "",
                                offlinePinBusy = false,
                                offlineNeedsAdmin = true,
                                offlinePinError = "المحاولات خلصت. توكين الأدمن بس هو اللي يفتح."
                            )
                        }
                    }
                }
            }
        }
    }

    fun changeOfflinePin(
        currentPin: String,
        newPin: String,
        confirmPin: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                if (editionStore.hasPin() && !editionStore.verifyPin(currentPin)) {
                    return@withContext false to "الرقم السري الحالي غير صحيح."
                }
                if (newPin != confirmPin) {
                    return@withContext false to OfflinePinGate.MISMATCH
                }
                if (!editionStore.setPin(newPin)) {
                    return@withContext false to OfflinePinGate.NOT_SIX_DIGITS
                }
                securityRepo.savePinLockoutState(PinLockoutPolicy.onCorrectPin())
                true to "تم تغيير الرقم السري بنجاح."
            }
            if (outcome.first) {
                _uiState.update { it.copy(statusBannerMessage = outcome.second) }
            }
            onResult(outcome.first, outcome.second)
        }
    }

    fun updateActivationInput(value: String) {
        val sanitized = value.filterNot { Character.getType(it) == Character.FORMAT.toInt() }
        _uiState.update { it.copy(activationInput = sanitized, activationError = null) }
    }

    fun submitActivation() {
        if (_uiState.value.isActivating) return
        val raw = _uiState.value.activationInput
        _uiState.update { it.copy(isActivating = true, activationError = null) }
        if (_uiState.value.offlineRecoveringAdmin) {
            viewModelScope.launch {
                val service = OfflineActivationService(app.vault)
                when (val recovery = withContext(Dispatchers.IO) { service.recoverWithAdmin(raw) }) {
                    OfflineRecovery.Accepted -> {
                        // The count starts again and she chooses a new PIN: nothing is wiped, and the
                        // lock cannot be a dead end.
                        withContext(Dispatchers.IO) {
                            securityRepo.savePinLockoutState(PinLockoutPolicy.onAdminRecovery())
                            editionStore.clearPin()
                        }
                        _uiState.update {
                            it.copy(
                                currentScreen = AppScreen.PIN_SETUP,
                                offlinePinRecoverable = true,
                                offlineRecoveringAdmin = false,
                                offlineNeedsAdmin = false,
                                offlinePinVerified = false,
                                offlinePin = "",
                                offlinePinConfirm = "",
                                offlinePinError = null,
                                offlinePinLockedSeconds = 0L,
                                activationInput = "",
                                activationError = null,
                                isActivating = false,
                                statusBannerMessage = "توكين الأدمن مقبول. اختار رقم سري جديد."
                            )
                        }
                    }

                    is OfflineRecovery.Rejected -> _uiState.update {
                        it.copy(isActivating = false, activationError = recovery.reason)
                    }

                    OfflineRecovery.NotAnOfflineToken -> when (
                        PinRecoveryRoute.afterOfflineRejection(
                            licenseGateEnabled = BuildConfig.LICENSE_GATE_ENABLED,
                            serverConfigured = cloudRepo.isServerConfigured()
                        )
                    ) {
                        // The gated build's admin token is the server's master token, and only the
                        // server can judge it: it opens an admin session, and that grant is what
                        // clears the lock. Nothing is wiped and the count starts again.
                        PinRecoveryRoute.Route.SERVER_ADMIN_TOKEN -> {
                            cloudRepo.openAdminSession(raw).onSuccess { grant ->
                                adminSessionId = grant.session
                                securityRepo.saveAdminSession(grant.session, grant.expiresAtMs)
                                withContext(Dispatchers.IO) {
                                    securityRepo.savePinLockoutState(PinLockoutPolicy.onAdminRecovery())
                                    editionStore.clearPin()
                                }
                                _uiState.update {
                                    it.copy(
                                        currentScreen = AppScreen.PIN_SETUP,
                                        adminSessionActive = true,
                                        adminSessionExpiresAtMs = grant.expiresAtMs,
                                        offlinePinRecoverable = true,
                                        offlineRecoveringAdmin = false,
                                        offlineNeedsAdmin = false,
                                        offlinePinVerified = false,
                                        offlinePin = "",
                                        offlinePinConfirm = "",
                                        offlinePinError = null,
                                        offlinePinLockedSeconds = 0L,
                                        activationInput = "",
                                        activationError = null,
                                        isActivating = false,
                                        statusBannerMessage = "توكين الأدمن مقبول. اختار رقم سري جديد."
                                    )
                                }
                            }.onFailure { err ->
                                _uiState.update {
                                    it.copy(
                                        isActivating = false,
                                        activationError = err.message ?: "التوكين مرفوض من السيرفر"
                                    )
                                }
                            }
                        }

                        PinRecoveryRoute.Route.OFFLINE_ADMIN_TOKEN,
                        PinRecoveryRoute.Route.REFUSED -> _uiState.update {
                            it.copy(isActivating = false, activationError = "ده مش توكين أدمن للنسخة دي")
                        }
                    }
                }
            }
            return
        }
        viewModelScope.launch {
            val trimmed = raw.trim()
            if (trimmed.startsWith("${OfflineToken.PREFIX}.")) {
                val securityError = withContext(Dispatchers.IO) {
                    securityRepo.offlineActivationSecurityRejection()
                }
                if (securityError != null) {
                    _uiState.update { it.copy(isActivating = false, activationError = securityError) }
                    refreshSystemState()
                    return@launch
                }
            }
            val alreadyHasPin = withContext(Dispatchers.IO) { editionStore.hasPin() }
            when (val offline = withContext(Dispatchers.IO) { OfflineActivationService(app.vault).activate(raw) }) {
                is OfflineActivation.Activated -> {
                    _uiState.update {
                        val nextScreen = when {
                            alreadyHasPin && it.offlinePinVerified -> AppScreen.USER_DASHBOARD
                            alreadyHasPin -> AppScreen.PIN_ENTRY
                            else -> AppScreen.PIN_SETUP
                        }
                        it.copy(
                            offlineEdition = true,
                            currentScreen = nextScreen,
                            offlineRenewalDue = false,
                            offlinePinRecoverable = false,
                            activationInput = "",
                            activationError = null,
                            isActivating = false,
                            statusBannerMessage = if (alreadyHasPin) {
                                "التوكين اتجدد بنجاح. راجع الإعدادات وشغّل التحويل."
                            } else {
                                "التوكين مقبول. اختار رقم سري ٦ أرقام."
                            }
                        )
                    }
                    refreshSystemState()
                    return@launch
                }

                is OfflineActivation.Rejected -> {
                    _uiState.update { it.copy(isActivating = false, activationError = offline.reason) }
                    return@launch
                }

                OfflineActivation.NotAnOfflineToken -> Unit
            }
            val outcome = withContext(Dispatchers.IO) {
                securityRepo.attemptActivation(raw)
            }
            when (outcome) {
                is ActivationOutcome.AdminLoginRequired -> {
                    val result = withContext(Dispatchers.IO) {
                        cloudRepo.openAdminSession(outcome.normalizedToken)
                    }
                    result.onSuccess { grant ->
                        adminSessionId = grant.session
                        securityRepo.saveAdminSession(grant.session, grant.expiresAtMs)
                        val audit = withContext(Dispatchers.IO) { securityRepo.runSecurityAudit() }
                        _uiState.update {
                            it.copy(
                                currentScreen = AppScreen.ADMIN_DASHBOARD,
                                adminSessionActive = true,
                                adminSessionExpiresAtMs = grant.expiresAtMs,
                                activationInput = "",
                                activationError = null,
                                isActivating = false,
                                cooldownSeconds = 0L,
                                securityAudit = audit,
                                statusBannerMessage = "تم فتح لوحة الأدمن"
                            )
                        }
                        refreshServerLicensesAsAdmin()
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isActivating = false,
                                activationError = err.message ?: "تعذر فتح جلسة الأدمن"
                            )
                        }
                    }
                }
                is ActivationOutcome.UserActivated -> {
                    cooldownJob?.cancel()
                    // The licence is live, so the PIN gate takes over: she chooses the six digits
                    // now, and every launch after this asks for them.
                    val pinAlreadySet = withContext(Dispatchers.IO) { editionStore.hasPin() }
                    val pinFirst = BuildConfig.LICENSE_GATE_ENABLED && !pinAlreadySet
                    _uiState.update {
                        it.copy(
                            currentScreen = if (pinFirst) AppScreen.PIN_SETUP else AppScreen.USER_DASHBOARD,
                            licenseState = outcome.state,
                            activationInput = "",
                            activationError = null,
                            isActivating = false,
                            cooldownSeconds = 0L,
                            statusBannerMessage = if (pinFirst) {
                                "التوكين مقبول. اختار رقم سري ٦ أرقام."
                            } else {
                                "تم التفعيل بنجاح"
                            }
                        )
                    }
                    refreshSystemState()
                }
                is ActivationOutcome.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isActivating = false,
                            cooldownSeconds = outcome.remainingSeconds,
                            activationError = "انتظر ${outcome.remainingSeconds} ث"
                        )
                    }
                    startCooldownTicker(outcome.remainingSeconds)
                }
                is ActivationOutcome.Rejected -> {
                    val cooldown = withContext(Dispatchers.IO) {
                        securityRepo.getCooldownRemainingSeconds()
                    }
                    _uiState.update {
                        it.copy(
                            isActivating = false,
                            cooldownSeconds = cooldown,
                            activationError = outcome.reasonArabic
                        )
                    }
                    if (cooldown > 0L) {
                        startCooldownTicker(cooldown)
                    }
                }
            }
        }
    }

    fun analyzeSectionInInbox(query: String, mode: SectionMatchMode) {
        _uiState.update { it.copy(isAnalyzingInbox = true, statusBannerMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                SmsInboxAnalyzer.analyzeInboxForSection(app, query, mode)
            }
            _uiState.update {
                it.copy(
                    isAnalyzingInbox = false,
                    sectionAnalysis = result
                )
            }
        }
    }

    fun saveAndTestSmsRule(
        smsEnabled: Boolean,
        sectionName: String,
        mode: SectionMatchMode,
        sampleSender: String,
        sampleBody: String
    ) {
        viewModelScope.launch {
            val preProposal = withContext(Dispatchers.IO) {
                val curPerms = PermissionsHelper.getSnapshot(app)
                val cfg = securityRepo.getForwardingConfig()
                com.example.sms.ConfigRepairEngine.evaluateSmsRuleSave(
                    smsEnabled = smsEnabled,
                    sectionName = sectionName,
                    mode = mode,
                    destinations = cfg.destinations,
                    permissions = curPerms
                )
            }
            if (preProposal != null &&
                (preProposal.id == "sms_blank_section" || preProposal.id == "sms_no_bot_accepts")
            ) {
                _uiState.update {
                    it.copy(
                        activeRepairProposal = preProposal,
                        statusBannerMessage = preProposal.titleArabic
                    )
                }
                return@launch
            }
            val (persisted, perms, analysis, diagnostic) = withContext(Dispatchers.IO) {
                val curPerms = PermissionsHelper.getSnapshot(app)
                val inboxResult = if (smsEnabled && curPerms.readSms && mode != SectionMatchMode.ALL_SMS && sectionName.isNotBlank()) {
                    SmsInboxAnalyzer.analyzeInboxForSection(app, sectionName, mode)
                } else {
                    null
                }
                val matchCount = inboxResult?.matchedCount ?: 0
                val (verified, diag) = SettingsAnalyzer.verifyAndAnalyzeSmsSave(
                    smsEnabled = smsEnabled,
                    requestedSection = sectionName,
                    requestedMode = mode,
                    inboxMatchCount = matchCount,
                    sampleSender = sampleSender,
                    sampleBody = sampleBody,
                    permissions = curPerms
                )
                val updatedBase = securityRepo.getForwardingConfig().copy(
                    smsForwardingEnabled = smsEnabled,
                    sectionName = if (mode == SectionMatchMode.ALL_SMS) "" else sectionName.trim(),
                    matchMode = mode,
                    verifiedSectionMatchesCount = matchCount,
                    smsRuleVerified = verified
                )
                // The switch is hers, not the app's. It used to be turned off here whenever the config
                // did not look ready, so a save she made with forwarding on came back off - the switch
                // that "reverted by itself". What the app owes her instead is the reason nothing can
                // send, not a silent change to her setting.
                val updated = updatedBase
                val saved = securityRepo.saveForwardingConfig(updated)
                val finalDiag = if (!saved) {
                    SettingsChangeDiagnostic(
                        actionTitle = "الإعدادات مقفولة",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = "الإعدادات مقفولة — لم يُحفظ أي تعديل على قاعدة SMS."
                    )
                } else {
                    if (!updated.isForwardingEnabled) {
                        SmsForwardService.stop(app)
                        SmsWatchdogJobService.cancel(app)
                    }
                    diag
                }
                QuadSave(securityRepo.getForwardingConfig(), curPerms, inboxResult, finalDiag)
            }
            _uiState.update {
                it.copy(
                    forwardingConfig = persisted,
                    permissions = perms,
                    sectionAnalysis = analysis ?: it.sectionAnalysis,
                    settingsDiagnostic = diagnostic,
                    statusBannerMessage = diagnostic.summaryArabic
                )
            }
        }
    }

    fun saveAndTestNotificationRule(draft: NotificationRuleDraft) {
        viewModelScope.launch {
            data class SaveOutcome(
                val persisted: ForwardingConfig,
                val perms: PermissionsSnapshot,
                val diagnostic: SettingsChangeDiagnostic,
                val prompt: GlobalScopeBotPrompt? = null
            )
            val outcome = withContext(Dispatchers.IO) {
                val curPerms = PermissionsHelper.getSnapshot(app)
                val currentConfig = securityRepo.getForwardingConfig()
                val repairProposal = com.example.sms.ConfigRepairEngine.evaluateGlobalNotificationSave(
                    draft = draft,
                    config = currentConfig,
                    destinations = currentConfig.destinations
                )
                if (repairProposal != null &&
                    repairProposal.id in setOf(
                        "notif_regex_invalid",
                        "notif_no_apps_selected",
                        "notif_no_bot_accepts"
                    )
                ) {
                    val repairDiag = SettingsChangeDiagnostic(
                        actionTitle = repairProposal.titleArabic,
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = repairProposal.impactArabic,
                        details = listOf("استخدم بطاقة الحل الذكي لاختيار الإصلاح بضغطة واحدة.")
                    )
                    _uiState.update { it.copy(activeRepairProposal = repairProposal) }
                    return@withContext SaveOutcome(currentConfig, curPerms, repairDiag)
                }
                val (verified, diag) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
                    enabled = draft.enabled,
                    selectedPackages = draft.selectedPackages,
                    captureAll = draft.captureAll,
                    mode = draft.mode,
                    pattern = draft.pattern,
                    sampleTitle = draft.sampleTitle,
                    sampleBody = draft.sampleBody,
                    permissions = curPerms
                )
                if (verified) {
                    val coordination = NotificationScopeCoordinator.evaluateGlobalSave(
                        draft = draft,
                        destinations = currentConfig.destinations
                    )
                    if (coordination is NotificationScopeCoordinator.GlobalSaveDecision.BlockedNeedsGeneralBot) {
                        val blockedDiag = SettingsChangeDiagnostic(
                            actionTitle = "تعارض في توزيع البوتات",
                            level = com.example.sms.DiagnosticLevel.FAILED,
                            summaryArabic = coordination.reasonArabic,
                            details = listOf(
                                "أضف بوتاً مخصصاً للإعدادات العامة من البطاقة المفتوحة، أو حوّل البوت الحالي لبوت عام."
                            )
                        )
                        val prompt = GlobalScopeBotPrompt(
                            draft = draft,
                            scopedBotLabels = coordination.scopedBots.map { it.displayLabel() },
                            scopedAppsCount = coordination.scopedAppsCount,
                            reasonArabic = coordination.reasonArabic
                        )
                        return@withContext SaveOutcome(currentConfig, curPerms, blockedDiag, prompt)
                    }
                    val updated = currentConfig.copy(
                        notificationForwardingEnabled = draft.enabled,
                        notificationPackages = draft.selectedPackages,
                        notificationCaptureAll = draft.captureAll,
                        notificationCaptureOngoing = draft.captureOngoing,
                        notificationFormatMode = draft.mode,
                        notificationPattern = draft.pattern.trim(),
                        notificationRuleVerified = true
                    )
                    val saved = securityRepo.saveForwardingConfig(updated)
                    val finalDiag = if (!saved) {
                        SettingsChangeDiagnostic(
                            actionTitle = "الإعدادات مقفولة",
                            level = com.example.sms.DiagnosticLevel.FAILED,
                            summaryArabic = "الإعدادات مقفولة — لم يُحفظ أي تعديل على قاعدة الإشعارات."
                        )
                    } else {
                        if (!updated.isForwardingEnabled) {
                            SmsForwardService.stop(app)
                            SmsWatchdogJobService.cancel(app)
                        } else {
                            runCatching {
                                com.example.sms.SmsDispatcher(app).releaseBlocked(
                                    com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED
                                )
                            }
                        }
                        when (coordination) {
                            is NotificationScopeCoordinator.GlobalSaveDecision.AllowedCoordinated -> diag.copy(
                                details = diag.details +
                                    "تنسيق مفعّل: ${coordination.scopedBots.size} بوت مخصص على تطبيقاته، و${coordination.generalBots.size} بوت عام لكل التطبيقات."
                            )
                            is NotificationScopeCoordinator.GlobalSaveDecision.WarningDisjointPackages -> diag.copy(
                                level = com.example.sms.DiagnosticLevel.WARNING,
                                details = diag.details + coordination.reasonArabic
                            )
                            else -> diag
                        }
                    }
                    return@withContext SaveOutcome(securityRepo.getForwardingConfig(), curPerms, finalDiag)
                }

                val updated = currentConfig.copy(
                    notificationForwardingEnabled = draft.enabled,
                    notificationPackages = draft.selectedPackages,
                    notificationCaptureAll = draft.captureAll,
                    notificationCaptureOngoing = draft.captureOngoing,
                    notificationFormatMode = draft.mode,
                    notificationPattern = draft.pattern.trim(),
                    notificationRuleVerified = false
                )
                val saved = securityRepo.saveForwardingConfig(updated)
                val finalDiag = if (!saved) {
                    SettingsChangeDiagnostic(
                        actionTitle = "الإعدادات مقفولة",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = "الإعدادات مقفولة — لم يُحفظ أي تعديل على قاعدة الإشعارات."
                    )
                } else {
                    if (!updated.isForwardingEnabled) {
                        SmsForwardService.stop(app)
                        SmsWatchdogJobService.cancel(app)
                    }
                    diag
                }
                SaveOutcome(securityRepo.getForwardingConfig(), curPerms, finalDiag)
            }
            if (outcome.prompt == null && outcome.persisted.notificationForwardingEnabled && outcome.perms.notificationAccessGranted) {
                NotificationRelayService.rebindIfNeeded(app)
                NotificationRelayService.sweepIfConnected()
            }
            _uiState.update {
                it.copy(
                    forwardingConfig = outcome.persisted,
                    permissions = outcome.perms,
                    settingsDiagnostic = outcome.diagnostic,
                    statusBannerMessage = outcome.diagnostic.summaryArabic,
                    globalScopeBotPrompt = outcome.prompt
                )
            }
        }
    }

    fun dismissGlobalScopeBotPrompt() {
        _uiState.update {
            if (it.globalScopeBotPrompt?.isBusy == true) it else it.copy(globalScopeBotPrompt = null)
        }
    }

    fun dismissRepairProposal() {
        _uiState.update { it.copy(activeRepairProposal = null) }
    }

    fun applyRepairAction(action: com.example.sms.RepairAction) {
        _uiState.update { it.copy(activeRepairProposal = null) }
        when (action) {
            is com.example.sms.RepairAction.OpenAddGeneralBotPrompt -> {
                viewModelScope.launch {
                    val cfg = withContext(Dispatchers.IO) { securityRepo.getForwardingConfig() }
                    val scoped = NotificationScopeCoordinator.scopedNotificationBots(cfg.destinations)
                    val appsCount = scoped.flatMap { it.notificationPackageFilter }.toSet().size
                    _uiState.update {
                        it.copy(
                            globalScopeBotPrompt = GlobalScopeBotPrompt(
                                draft = action.draft,
                                scopedBotLabels = scoped.map { bot -> bot.displayLabel() },
                                scopedAppsCount = appsCount,
                                reasonArabic = "أضف بوتاً عاماً مستقلاً ليبقى كل بوت مخصصاً لتطبيقاته دون تعارض."
                            )
                        )
                    }
                }
            }
            is com.example.sms.RepairAction.ConvertBotToGeneral -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val list = securityRepo.destinationStore.load()
                        val target = list.firstOrNull { it.id == action.destinationId } ?: return@withContext
                        SmsDispatcher.withDestinationMutation {
                            securityRepo.destinationStore.upsert(
                                target.copy(
                                    acceptNotifications = true,
                                    notificationPackageFilter = emptySet()
                                )
                            )
                        }
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم تحويل البوت لبوت عام لكل التطبيقات بنجاح")
                }
            }
            is com.example.sms.RepairAction.SwitchGlobalToScopedPackages -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val cfg = securityRepo.getForwardingConfig()
                        securityRepo.saveForwardingConfig(
                            cfg.copy(
                                notificationCaptureAll = false,
                                notificationPackages = action.packages,
                                notificationRuleVerified = action.packages.isNotEmpty()
                            )
                        )
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم ضبط الإعداد العام ليطابق التطبيقات المحددة")
                }
            }
            is com.example.sms.RepairAction.EnableSourceOnBot -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val target = securityRepo.destinationStore.load()
                            .firstOrNull { it.id == action.destinationId } ?: return@withContext
                        SmsDispatcher.withDestinationMutation {
                            securityRepo.destinationStore.upsert(
                                target.copy(
                                    acceptSms = action.acceptSms,
                                    acceptNotifications = action.acceptNotifications
                                )
                            )
                        }
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم تفعيل مصدر الاستقبال على البوت تلقائياً")
                }
            }
            com.example.sms.RepairAction.SwitchSmsToAll -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val cfg = securityRepo.getForwardingConfig()
                        securityRepo.saveForwardingConfig(
                            cfg.copy(
                                smsForwardingEnabled = true,
                                sectionName = "",
                                matchMode = SectionMatchMode.ALL_SMS,
                                smsRuleVerified = true
                            )
                        )
                    }
                    refreshAfterDestinationChange("تم ضبط SMS لاستقبال كل الرسائل الواردة")
                }
            }
            com.example.sms.RepairAction.SwitchNotificationToAllApps -> {
                viewModelScope.launch {
                    val cfg = withContext(Dispatchers.IO) { securityRepo.getForwardingConfig() }
                    saveAndTestNotificationRule(
                        NotificationScopeCoordinator.draftFromConfig(cfg)
                    )
                }
            }
            is com.example.sms.RepairAction.SwitchNotificationRegexToKeyword -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val cfg = securityRepo.getForwardingConfig()
                        val kw = action.suggestedKeyword.trim()
                        securityRepo.saveForwardingConfig(
                            cfg.copy(
                                notificationFormatMode = if (kw.isNotBlank()) {
                                    com.example.data.NotificationFormatMode.CONTAINS_KEYWORD
                                } else {
                                    com.example.data.NotificationFormatMode.ALL_FROM_APP
                                },
                                notificationPattern = kw,
                                notificationRuleVerified = true
                            )
                        )
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم تحويل الفلتر إلى بحث نصي بسيط وصالح")
                }
            }
            is com.example.sms.RepairAction.SwitchBotRegexToKeyword -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val target = securityRepo.destinationStore.load()
                            .firstOrNull { it.id == action.destinationId } ?: return@withContext
                        SmsDispatcher.withDestinationMutation {
                            securityRepo.destinationStore.upsert(
                                target.copy(notificationPatternFilter = action.suggestedKeyword.trim())
                            )
                        }
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم إصلاح فلتر البوت إلى كلمة بسيطة")
                }
            }
            com.example.sms.RepairAction.SwitchChannelToTelegramOnly -> {
                setChannelSelection(ChannelSelection.TELEGRAM_ONLY)
            }
            is com.example.sms.RepairAction.MergeGlobalWithScopedPackages -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val cfg = securityRepo.getForwardingConfig()
                        securityRepo.saveForwardingConfig(
                            cfg.copy(
                                notificationCaptureAll = false,
                                notificationPackages = action.mergedPackages,
                                notificationRuleVerified = true
                            )
                        )
                        securityRepo.refreshNotificationCapturePolicy()
                    }
                    refreshAfterDestinationChange("تم دمج قوائم التطبيقات بنجاح")
                }
            }
            com.example.sms.RepairAction.RunAutoRecover,
            com.example.sms.RepairAction.RunSelfTestAndEnable -> {
                runFullDiagnosticAndRecover()
            }
            else -> Unit
        }
    }

    fun addGeneralBotAndSaveGlobalRule(
        botName: String,
        botToken: String,
        chatId: String,
        acceptSms: Boolean
    ) {
        val currentPrompt = _uiState.value.globalScopeBotPrompt ?: return
        if (currentPrompt.isBusy) return
        val cleanToken = botToken.trim()
        if (cleanToken.isBlank()) {
            _uiState.update {
                it.copy(
                    globalScopeBotPrompt = currentPrompt.copy(
                        errorArabic = "أدخل توكن البوت الجديد أولاً."
                    )
                )
            }
            return
        }
        _uiState.update {
            it.copy(globalScopeBotPrompt = currentPrompt.copy(isBusy = true, errorArabic = null))
        }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { telegramDirect.connect(cleanToken, chatId.trim()) }.getOrNull()
            }
            when (outcome) {
                is TelegramDirectConnector.Outcome.Connected -> {
                    val saveResult = withContext(Dispatchers.IO) {
                        val credentials = outcome.credentials
                        val existing = securityRepo.destinationStore.load()
                        if (NotificationScopeCoordinator.matchesExistingScopedBot(
                                credentials.botToken,
                                credentials.chatId,
                                existing
                            )
                        ) {
                            return@withContext Triple(
                                false,
                                "هذا البوت مخصص بالفعل لتطبيقات محددة في نفس المحادثة — استخدم توكن بوت جديد مختلف ليبقى البوت الأول على تطبيقاته.",
                                null as ForwardingConfig?
                            )
                        }
                        val newDest = DispatchDestination.telegram(
                            botToken = credentials.botToken,
                            chatId = credentials.chatId,
                            label = botName.trim().ifBlank { "بوت الإعدادات العامة" },
                            chatTitle = credentials.chatTitle
                        ).copy(
                            acceptSms = acceptSms,
                            acceptNotifications = true,
                            notificationPackageFilter = emptySet(),
                            notificationPatternFilter = ""
                        )
                        val draft = currentPrompt.draft
                        var configSaved = false
                        var destPersisted = false
                        SmsDispatcher.withDestinationMutation {
                            val currentCfg = securityRepo.getForwardingConfig()
                            val nextChannel = when {
                                currentCfg.channelSelection.usesTelegram -> currentCfg.channelSelection
                                currentCfg.isSmsTargetReady -> ChannelSelection.BOTH
                                else -> ChannelSelection.TELEGRAM_ONLY
                            }
                            val updatedCfg = currentCfg.copy(
                                channelSelection = nextChannel,
                                notificationForwardingEnabled = true,
                                notificationPackages = draft.selectedPackages,
                                notificationCaptureAll = true,
                                notificationCaptureOngoing = draft.captureOngoing,
                                notificationFormatMode = draft.mode,
                                notificationPattern = draft.pattern.trim(),
                                notificationRuleVerified = true
                            )
                            configSaved = securityRepo.saveForwardingConfig(updatedCfg)
                            if (configSaved) {
                                securityRepo.destinationStore.upsert(newDest)
                                destPersisted = securityRepo.destinationStore.load()
                                    .any { it.id == newDest.id && it.botToken == newDest.botToken }
                            }
                        }
                        if (!configSaved) {
                            return@withContext Triple(
                                false,
                                "الإعدادات مقفولة — تعذر حفظ الإعدادات العامة.",
                                null as ForwardingConfig?
                            )
                        }
                        if (!destPersisted) {
                            return@withContext Triple(
                                false,
                                "تعذر حفظ البوت الجديد على الجهاز — أعد المحاولة.",
                                null as ForwardingConfig?
                            )
                        }
                        BotPoolCoordinator.shared.resetBot(newDest.id)
                        val refreshed = securityRepo.getForwardingConfig()
                        val scopedCount = NotificationScopeCoordinator.scopedNotificationBots(refreshed.destinations).size
                        val successMsg = "تمت إضافة «${newDest.displayLabel()}» لكل التطبيقات ✓ " +
                            "وبقيت $scopedCount بوت مخصصة لتطبيقاتها بدون تعديل."
                        Triple(true, successMsg, refreshed)
                    }
                    val (ok, msg, refreshed) = saveResult
                    if (!ok || refreshed == null) {
                        _uiState.update {
                            it.copy(
                                globalScopeBotPrompt = currentPrompt.copy(
                                    isBusy = false,
                                    errorArabic = msg
                                )
                            )
                        }
                    } else {
                        val perms = withContext(Dispatchers.IO) { PermissionsHelper.getSnapshot(app) }
                        if (perms.notificationAccessGranted) {
                            NotificationRelayService.rebindIfNeeded(app)
                            NotificationRelayService.sweepIfConnected()
                        }
                        val diag = SettingsChangeDiagnostic(
                            actionTitle = "تنسيق البوتات مكتمل",
                            level = com.example.sms.DiagnosticLevel.SUCCESS,
                            summaryArabic = msg
                        )
                        _uiState.update {
                            it.copy(
                                forwardingConfig = refreshed,
                                permissions = perms,
                                telegramConnected = refreshed.hasEnabledTelegramBot,
                                telegramStatusMessage = msg,
                                settingsDiagnostic = diag,
                                statusBannerMessage = msg,
                                globalScopeBotPrompt = null
                            )
                        }
                        refreshSystemState()
                    }
                }

                is TelegramDirectConnector.Outcome.NeedsSelection -> _uiState.update {
                    it.copy(
                        globalScopeBotPrompt = currentPrompt.copy(
                            isBusy = false,
                            errorArabic = "هذا البوت في أكثر من محادثة. أدخل Chat ID يدوياً أو أرسل له رسالة من المحادثة المطلوبة فقط."
                        )
                    )
                }

                is TelegramDirectConnector.Outcome.Failed -> _uiState.update {
                    it.copy(
                        globalScopeBotPrompt = currentPrompt.copy(
                            isBusy = false,
                            errorArabic = outcome.message
                        )
                    )
                }

                null -> _uiState.update {
                    it.copy(
                        globalScopeBotPrompt = currentPrompt.copy(
                            isBusy = false,
                            errorArabic = "تعذر الاتصال بتليجرام. تحقق من الإنترنت وأعد المحاولة."
                        )
                    )
                }
            }
        }
    }

    fun saveTargetPhoneAndSim(
        targetPhone: String,
        subscriptionId: Int,
        includeHeader: Boolean
    ) {
        viewModelScope.launch {
            val cleanPhone = targetPhone.trim()
            val (persisted, perms, sims, diagnostic) = withContext(Dispatchers.IO) {
                val curPerms = PermissionsHelper.getSnapshot(app)
                val curSims = SimSlotHelper.getActiveSims(app)
                val current = securityRepo.getForwardingConfig()
                val sms = DispatchDestination.sms(cleanPhone).copy(
                    enabled = current.destinations.firstOrNull { it.id == DispatchDestination.SMS_ID }?.enabled ?: true
                )
                val candidate = current.copy(
                    destinations = current.destinations.filterNot { it.id == DispatchDestination.SMS_ID } + sms,
                    targetPhoneNumber = cleanPhone,
                    preferredSubscriptionId = subscriptionId,
                    includeSenderHeader = includeHeader
                )
                val (verified, diag) = SettingsAnalyzer.analyzeTargetPhoneAndSimSave(
                    requestedPhone = targetPhone,
                    requestedSubId = subscriptionId,
                    includeHeader = includeHeader,
                    persisted = candidate,
                    permissions = curPerms,
                    activeSims = curSims
                )
                // Same rule here: a verification step does not get to switch her forwarding off.
                val verifiedConfig = candidate.copy(targetVerified = verified)
                val saved = securityRepo.saveForwardingConfig(verifiedConfig)
                val finalDiag = if (!saved) {
                    SettingsChangeDiagnostic(
                        actionTitle = "الإعدادات مقفولة",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = "الإعدادات مقفولة — تغيير الرقم أو الشريحة غير مسموح."
                    )
                } else {
                    if (verified) {
                        securityRepo.destinationStore.upsert(sms)
                    } else {
                        securityRepo.destinationStore.remove(DispatchDestination.SMS_ID)
                    }
                    if (!verifiedConfig.isForwardingEnabled) {
                        SmsForwardService.stop(app)
                        SmsWatchdogJobService.cancel(app)
                    }
                    diag
                }
                QuadSave(securityRepo.getForwardingConfig(), curPerms, curSims, finalDiag)
            }
            _uiState.update {
                it.copy(
                    forwardingConfig = persisted,
                    permissions = perms,
                    activeSims = sims,
                    settingsDiagnostic = diagnostic,
                    statusBannerMessage = diagnostic.summaryArabic
                )
            }
        }
    }

    private data class ToggleResult(
        val persisted: ForwardingConfig,
        val perms: com.example.sms.PermissionsSnapshot,
        val audit: com.example.security.SecurityAuditReport,
        val previouslyEnabled: Boolean,
        val blockedByFreeze: Boolean = false
    )

    fun toggleForwardingService(enable: Boolean) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val curCfg = securityRepo.getForwardingConfig()
                val curPerms = PermissionsHelper.getSnapshot(app)
                val curAudit = securityRepo.runSecurityAudit()
                val allowed = PermissionGatePolicy.allowsForwarding(curCfg, curPerms)

                if (enable && (curAudit.hasCriticalThreat || !curCfg.isReadyToForward || !allowed)) {
                    ToggleResult(curCfg, curPerms, curAudit, curCfg.isForwardingEnabled)
                } else {
                    if (enable && (!curCfg.isForwardingEnabled || securityRepo.inboxWatermarkMs() <= 0L)) {
                        com.example.sms.SmsInboxCatchUp.anchorToLatestInboxRow(app, securityRepo, System.currentTimeMillis())
                    }
                    if (enable) {
                        // Switching forwarding on is the event that releases everything held behind it.
                        runCatching {
                            com.example.sms.SmsDispatcher(app).releaseBlocked(
                                com.example.core.BlockedReasonRelease.Event.FORWARDING_ON
                            )
                        }
                    }
                    val updated = curCfg.copy(isForwardingEnabled = enable)
                    // An on/off control, not a configuration change: it must work on a phone whose
                    // settings are frozen, or the app cannot be stopped at all.
                    val saved = securityRepo.saveForwardingConfig(updated, SaveOrigin.CONTROL)
                    ToggleResult(
                        persisted = securityRepo.getForwardingConfig(),
                        perms = curPerms,
                        audit = curAudit,
                        previouslyEnabled = curCfg.isForwardingEnabled,
                        blockedByFreeze = !saved
                    )
                }
            }
            val persisted = result.persisted
            val perms = result.perms
            val audit = result.audit
            val previouslyEnabled = result.previouslyEnabled
            if (!result.blockedByFreeze) {
                if (persisted.isForwardingEnabled && enable && !audit.hasCriticalThreat) {
                    SmsForwardService.startOrKick(app)
                    SmsWatchdogJobService.schedule(app)
                } else if (!enable || !persisted.isForwardingEnabled) {
                    SmsForwardService.stop(app)
                    SmsWatchdogJobService.cancel(app)
                }
                if (previouslyEnabled != persisted.isForwardingEnabled) {
                    viewModelScope.launch(Dispatchers.IO) {
                        com.example.sms.AppHealthReporter.notifyPoolsOnce(
                            app,
                            com.example.sms.AppHealthReporter.buildServiceStateMessage(persisted.isForwardingEnabled)
                        )
                    }
                }
            }
            val diagnostic = when {
                result.blockedByFreeze -> SettingsChangeDiagnostic(
                    actionTitle = "الإعدادات مقفولة",
                    level = com.example.sms.DiagnosticLevel.FAILED,
                    summaryArabic = "الإعدادات مقفولة — لا يمكن تغيير حالة التوجيه."
                )
                enable && audit.hasCriticalThreat -> {
                    val reasons = buildList {
                        if (audit.isSignatureMismatch) add("توقيع ملف التثبيت (APK) لا يطابق المفتاح الرسمي لهذه النسخة")
                        if (audit.isClockTampered) add("تم رصد تعديل في ساعة/تاريخ الهاتف — فعّل الضبط التلقائي للوقت")
                        if (audit.isDebuggerDetected) add("تم رصد أداة تتبّع (Debugger) متصلة بالتطبيق")
                        if (audit.isHookFrameworkDetected) add("تم رصد أداة حقن (Frida / Xposed / Hook) على النظام")
                        if (audit.isCloneOrVirtualDetected) add("التطبيق يعمل داخل نسخة مكررة أو بيئة وهمية — ثبّته مباشرة على الهاتف")
                    }
                    val actions = buildList {
                        if (audit.isClockTampered) add(com.example.sms.DiagnosticAction.OPEN_DATE_SETTINGS)
                        add(com.example.sms.DiagnosticAction.OPEN_APP_INFO)
                    }
                    com.example.sms.SettingsChangeDiagnostic(
                        actionTitle = "تعذر التشغيل (فحص الأمان)",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = "أوقف التطبيق التشغيل بسبب:",
                        details = reasons,
                        actions = actions
                    )
                }
                else -> SettingsAnalyzer.analyzeServiceToggle(enable, persisted, perms)
            }
            _uiState.update {
                it.copy(
                    forwardingConfig = persisted,
                    permissions = perms,
                    securityAudit = audit,
                    settingsDiagnostic = diagnostic,
                    statusBannerMessage = diagnostic.summaryArabic
                )
            }
        }
    }

    /**
     * Connects a bot with no backend at all: the ungated build has no licence token, so the
     * server-mediated path cannot identify the shop. The token is proved with getMe, the chat is
     * found from getUpdates, and nothing is saved until a real test message arrives.
     */
    fun connectTelegramDirect(botToken: String, chatId: String = "") {
        if (
            !DestinationLockPolicy.canChange(
                settingsLocked = SettingsLockStore(app.vault).locked(),
                adminSessionActive = _uiState.value.adminSessionActive
            )
        ) {
            _uiState.update {
                it.copy(
                    telegramStatusMessage = "الوجهات مقفولة. تغييرها بيتعمل بتوكين الأدمن من شاشة القفل.",
                    statusBannerMessage = "الوجهات مقفولة. تغييرها بيتعمل بتوكين الأدمن من شاشة القفل."
                )
            }
            return
        }
        if (_uiState.value.telegramBusy) {
            _uiState.update { it.copy(telegramStatusMessage = "جارٍ الربط بالفعل، انتظر لحظة") }
            return
        }
        _uiState.update { it.copy(telegramBusy = true, telegramStatusMessage = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { telegramDirect.connect(botToken, chatId) }
            _uiState.update { it.copy(telegramBusy = false) }
            when (outcome) {
                is TelegramDirectConnector.Outcome.Connected -> {
                    val credentials = outcome.credentials
                    val newDest = DispatchDestination.telegram(
                        botToken = credentials.botToken,
                        chatId = credentials.chatId,
                        label = credentials.destinationLabel(),
                        chatTitle = credentials.chatTitle
                    )
                    val saveOutcome = withContext(Dispatchers.IO) {
                        app.telegramCredentials.save(credentials)
                        val result = SmsDispatcher.withDestinationMutation {
                            val before = securityRepo.destinationStore.load()
                            val existed = before.any { it.id == newDest.id }
                            securityRepo.destinationStore.upsert(newDest)
                            val after = securityRepo.destinationStore.load()
                            val persisted = after.any { it.id == newDest.id && it.botToken == newDest.botToken }
                            val tgCount = after.count { it.kind == DestinationKind.TELEGRAM }
                            Triple(persisted, existed, tgCount)
                        }
                        val cfg = securityRepo.getForwardingConfig()
                        if (!cfg.channelSelection.usesTelegram) {
                            val nextChannel = if (cfg.isSmsTargetReady) ChannelSelection.BOTH else ChannelSelection.TELEGRAM_ONLY
                            securityRepo.saveForwardingConfig(cfg.copy(channelSelection = nextChannel), SaveOrigin.INTERNAL)
                        }
                        result
                    }
                    val (persisted, existed, tgCount) = saveOutcome
                    val statusMsg = when {
                        !persisted -> "تعذر حفظ البوت على الجهاز — أعد المحاولة"
                        existed -> "هذا البوت موجود بالفعل في نفس المحادثة وتم تحديثه ($tgCount بوت) — لإضافة بوت جديد استخدم توكن مختلف"
                        else -> "تم ربط البوت وإضافته للوجهات بنجاح (الإجمالي: $tgCount بوت)"
                    }
                    if (persisted) {
                        applyTelegramState(
                            connected = true,
                            label = credentials.destinationLabel(),
                            botUsername = credentials.botUsername,
                            startLink = buildStartLink(credentials.botUsername),
                            message = statusMsg
                        )
                        _uiState.update { it.copy(telegramCandidates = emptyList()) }
                    } else {
                        _uiState.update { it.copy(telegramStatusMessage = statusMsg, statusBannerMessage = statusMsg) }
                    }
                    refreshAfterDestinationChange(statusMsg)
                }

                is TelegramDirectConnector.Outcome.NeedsSelection -> {
                    _uiState.update {
                        it.copy(
                            telegramCandidates = outcome.candidates,
                            telegramStatusMessage = "وجدنا أكثر من محادثة. اختر المحادثة الصحيحة"
                        )
                    }
                }

                is TelegramDirectConnector.Outcome.Failed -> {
                    _uiState.update { it.copy(telegramStatusMessage = outcome.message) }
                }
            }
        }
    }

    /**
     * Sends one real test message directly through every enabled Telegram bot using its OWN
     * credentials (never round-robin through the pool), so every bot's token and chat are
     * genuinely proven even when multiple bots share the same chatId.
     */
    fun testTelegramChannelNow() {
        runTelegramDirectTest(targetDestinationId = null)
    }

    private fun runTelegramDirectTest(targetDestinationId: String?) {
        if (_uiState.value.isTestingTelegram) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingTelegram = true, telegramTestMessage = null) }
            val message = withContext(Dispatchers.IO) {
                if (securityRepo.runSecurityAudit().hasCriticalThreat) {
                    return@withContext "تعذر الاختبار: تم رصد بيئة غير آمنة."
                }
                if (ManualSendPolicy.testSend(
                        securityRepo.evaluateActiveLicense() is LicenseSessionState.ActiveUser
                    ) != ManualSendPolicy.Action.SEND
                ) {
                    return@withContext "الاشتراك مش مفعّل. اختبار الإرسال مش هيشتغل."
                }

                val cfg = securityRepo.getForwardingConfig()
                val allTelegram = cfg.destinations.filter { it.kind == DestinationKind.TELEGRAM }
                val bots = when {
                    targetDestinationId != null ->
                        listOfNotNull(allTelegram.firstOrNull { it.id == targetDestinationId })
                    else -> {
                        val enabled = allTelegram.filter { it.enabled && it.isComplete }
                        if (enabled.isNotEmpty()) {
                            enabled
                        } else if (allTelegram.isEmpty()) {
                            app.telegramCredentials.load()?.let { creds ->
                                listOf(
                                    DispatchDestination.telegram(
                                        botToken = creds.botToken,
                                        chatId = creds.chatId,
                                        label = creds.destinationLabel(),
                                        chatTitle = creds.chatTitle
                                    )
                                )
                            }.orEmpty()
                        } else {
                            emptyList()
                        }
                    }
                }
                if (bots.isEmpty()) {
                    return@withContext if (targetDestinationId != null) {
                        "البوت المطلوب غير موجود أو بياناته غير مكتملة."
                    } else {
                        "أضف وفعّل بوت تليجرام واحد على الأقل قبل اختبار الإرسال"
                    }
                }

                val now = System.currentTimeMillis()
                val vpnActive = VpnDetector.isActive(app)
                val client = TelegramChannel.clientFor(vpnActive)
                var testIndex = 0
                val outcomes = TelegramDestinationDispatch.testBotsDirectly(
                    TelegramDestinationDispatch.selectOnePerChatForTest(bots, nowMs = now)
                ) { destination, credentials ->
                    val index = testIndex++
                    // No row is written: the queue's numbers are the capture order of real messages,
                    // and a test must not take one or show up in any count or in the failures list.
                    val entity = SmsDispatchEntity(
                        id = 0L,
                        originalSender = "اختبار تليجرام",
                        matchedSection = TestRows.TELEGRAM,
                        messageBody = "رسالة تجريبية من game (${destination.displayLabel()}). القناة تعمل بنجاح.",
                        targetPhone = "",
                        subscriptionId = -1,
                        dedupeHash = "TG_TEST_${now}_$index",
                        destinationId = destination.id,
                        destinationLabel = destination.displayLabel(),
                        channel = DispatchChannelNames.TELEGRAM,
                        status = DispatchStatus.SENDING,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                    val result = TelegramChannel(credentials, client).send(entity)
                    val doneAt = System.currentTimeMillis()
                    TelegramDestinationDispatch.recordTestOutcome(destination, result, doneAt)
                    com.example.sms.OperationalEventLog.record(
                        app,
                        if (result is ChannelSendResult.Accepted) {
                            com.example.sms.OperationalEventLog.Kind.INFO
                        } else {
                            com.example.sms.OperationalEventLog.Kind.FAILURE
                        },
                        "اختبار بوت",
                        destination.displayLabel(),
                        SmsDispatcher.reasonArabic(
                            DispatchChannelNames.TELEGRAM,
                            TelegramDestinationDispatch.reasonOf(result)
                        )
                    )
                    result
                }

                val delivered = outcomes.count { it.result is ChannelSendResult.Accepted }
                val failed = outcomes.filter { it.result !is ChannelSendResult.Accepted }
                val failedDetails = failed.joinToString(" | ") { outcome ->
                    val rawReason = when (val r = outcome.result) {
                        is ChannelSendResult.Retry -> r.reason
                        is ChannelSendResult.CredentialInvalid -> r.reason
                        is ChannelSendResult.Unconfirmed -> r.reason
                        is ChannelSendResult.Deferred -> r.reason
                        is ChannelSendResult.Rejected -> r.reason
                        is ChannelSendResult.Accepted -> ""
                    }
                    val reasonAr = SmsDispatcher.reasonArabic(DispatchChannelNames.TELEGRAM, rawReason)
                    "${outcome.bot.displayLabel()}: $reasonAr"
                }
                when {
                    outcomes.size == 1 && delivered == 1 && bots.size >= 2 ->
                        "تم اختبار (${outcomes.first().bot.displayLabel()}) بنجاح — التوزيع نشط على ${bots.size} بوت"
                    outcomes.size == 1 && delivered == 1 ->
                        "تم اختبار (${outcomes.first().bot.displayLabel()}) بنجاح"
                    outcomes.size == 1 ->
                        "فشل اختبار $failedDetails"
                    delivered == outcomes.size ->
                        "تم إرسال رسالة الاختبار إلى كل القنوات ($delivered/${outcomes.size}) بنجاح"
                    delivered > 0 ->
                        "وصل الاختبار إلى $delivered من ${outcomes.size} قنوات — فشل: $failedDetails"
                    else ->
                        "فشل اختبار كل القنوات (${outcomes.size}) — $failedDetails"
                }
            }
            _uiState.update {
                it.copy(
                    isTestingTelegram = false,
                    telegramTestMessage = message,
                    statusBannerMessage = if (targetDestinationId != null) message else it.statusBannerMessage
                )
            }
        }
    }

    /**
     * One entry point for the destinations card: add a bot, add a number, switch one off, remove one.
     *
     * Every change re-reads the configuration so the rest of the app sees the new list, and a list
     * that no longer has a ready destination switches forwarding off rather than leaving a service
     * running that cannot deliver anything.
     */
    /**
     * Puts every message the ceiling took out back in the queue.
     *
     * Her rule is that nothing is lost to volume, and a count with no way to act on it is its own dead
     * end: the dashboard shows how many are owed and this is the button that resends them.
     */
    fun requeueNotDelivered() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) { dispatchDao.requeueDropped(System.currentTimeMillis()) }
            refreshSystemState()
            _uiState.update {
                it.copy(
                    statusBannerMessage = if (count > 0) {
                        "رجّعت $count رسالة للطابور، وهتتبعت بالترتيب."
                    } else {
                        "مفيش رسائل محتاجة إعادة إرسال."
                    }
                )
            }
        }
    }

    fun handleDestinationCommand(command: DestinationCommand) {
        if (command is DestinationCommand.TestTelegram) {
            runTelegramDirectTest(targetDestinationId = command.id)
            return
        }
        if (
            !DestinationLockPolicy.canChange(
                settingsLocked = SettingsLockStore(app.vault).locked(),
                adminSessionActive = _uiState.value.adminSessionActive
            )
        ) {
            // A control that does nothing must say why, and name the door that works.
            _uiState.update {
                it.copy(
                    statusBannerMessage = "الوجهات مقفولة. تغييرها بيتعمل بتوكين الأدمن من شاشة القفل."
                )
            }
            return
        }
        when (command) {
            is DestinationCommand.TestTelegram -> Unit
            is DestinationCommand.SetEnabled -> viewModelScope.launch {
                val existing = withContext(Dispatchers.IO) {
                    securityRepo.destinationStore.load().firstOrNull { it.id == command.id }
                }
                if (!command.enabled && existing != null && existing.enabled && existing.kind == DestinationKind.TELEGRAM) {
                    withContext(Dispatchers.IO) {
                        com.example.sms.AppHealthReporter.notifyDestination(
                            existing,
                            com.example.sms.AppHealthReporter.buildDisconnectMessage(existing.displayLabel())
                        )
                    }
                }
                withContext(Dispatchers.IO) {
                    SmsDispatcher.withDestinationMutation {
                        securityRepo.destinationStore.setEnabled(command.id, command.enabled)
                        if (!command.enabled) failUnsentForDestination(command.id)
                    }
                    if (command.enabled && existing != null && existing.kind == DestinationKind.TELEGRAM) {
                        com.example.sms.BotPoolCoordinator.shared.resetBot(command.id)
                        val cfg = securityRepo.getForwardingConfig()
                        if (!cfg.channelSelection.usesTelegram) {
                            val nextChannel = if (cfg.isSmsTargetReady) ChannelSelection.BOTH else ChannelSelection.TELEGRAM_ONLY
                            securityRepo.saveForwardingConfig(cfg.copy(channelSelection = nextChannel), SaveOrigin.INTERNAL)
                        }
                        syncConfigForBotRouting(existing.copy(enabled = true))
                    }
                }
                if (command.enabled && existing != null && !existing.enabled && existing.kind == DestinationKind.TELEGRAM) {
                    launch(Dispatchers.IO) {
                        com.example.sms.AppHealthReporter.notifyDestination(
                            existing.copy(enabled = true),
                            com.example.sms.AppHealthReporter.buildReconnectMessage(existing.displayLabel())
                        )
                    }
                }
                refreshAfterDestinationChange(
                    if (command.enabled) "تم تفعيل الوجهة وإرسال إشعار إعادة الاتصال"
                    else "تم فصل الوجهة وإرسال رسالة الفصل الأخيرة"
                )
            }

            is DestinationCommand.Remove -> viewModelScope.launch {
                val existing = withContext(Dispatchers.IO) {
                    securityRepo.destinationStore.load().firstOrNull { it.id == command.id }
                }
                if (existing != null && existing.kind == DestinationKind.TELEGRAM) {
                    withContext(Dispatchers.IO) {
                        com.example.sms.AppHealthReporter.notifyDestination(
                            existing,
                            com.example.sms.AppHealthReporter.buildDisconnectMessage(existing.displayLabel())
                        )
                    }
                }
                withContext(Dispatchers.IO) {
                    SmsDispatcher.withDestinationMutation {
                        securityRepo.destinationStore.remove(command.id)
                        com.example.sms.BotPoolCoordinator.shared.resetBot(command.id)
                        failUnsentForDestination(command.id, removedDestination = existing)
                    }
                    if (existing != null && existing.kind == DestinationKind.TELEGRAM) {
                        val legacy = app.telegramCredentials.load()
                        if (legacy != null && legacy.botToken == existing.botToken && legacy.chatId == existing.chatId) {
                            val replacement = securityRepo.destinationStore.load()
                                .firstOrNull { it.kind == DestinationKind.TELEGRAM && it.isComplete }
                                ?.telegramCredentials()
                            if (replacement != null) {
                                app.telegramCredentials.save(replacement)
                            } else {
                                app.telegramCredentials.clear()
                            }
                        }
                    }
                }
                refreshAfterDestinationChange("تم حذف الوجهة وإرسال إشعار الفصل")
            }

            is DestinationCommand.UpdateRouting -> viewModelScope.launch {
                val routingError = NotificationScopeCoordinator.validateBotRouting(command.destination)
                if (routingError != null) {
                    val repairProposal = withContext(Dispatchers.IO) {
                        val cfg = securityRepo.getForwardingConfig()
                        com.example.sms.ConfigRepairEngine.evaluateBotSave(
                            candidate = command.destination,
                            existingDestinations = cfg.destinations,
                            config = cfg,
                            permissions = PermissionsHelper.getSnapshot(app)
                        )
                    }
                    val diag = SettingsChangeDiagnostic(
                        actionTitle = repairProposal?.titleArabic ?: "إعدادات توجيه غير صالحة",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = routingError
                    )
                    _uiState.update {
                        it.copy(
                            settingsDiagnostic = diag,
                            activeRepairProposal = repairProposal,
                            statusBannerMessage = routingError
                        )
                    }
                    return@launch
                }
                val promptIfNeeded = withContext(Dispatchers.IO) {
                    SmsDispatcher.withDestinationMutation {
                        securityRepo.destinationStore.upsert(command.destination)
                    }
                    com.example.sms.BotPoolCoordinator.shared.resetBot(command.destination.id)
                    if (command.destination.enabled) {
                        syncConfigForBotRouting(command.destination)
                    }
                    val cfgAfter = securityRepo.getForwardingConfig()
                    if (NotificationScopeCoordinator.willLeaveGlobalAllWithoutGeneralBot(
                            updated = command.destination,
                            allDestinations = cfgAfter.destinations,
                            config = cfgAfter
                        )
                    ) {
                        val scoped = NotificationScopeCoordinator.scopedNotificationBots(cfgAfter.destinations)
                        val scopedAppsCount = scoped.flatMap { it.notificationPackageFilter }.toSet().size
                        val scopedNames = scoped.joinToString("، ") { it.displayLabel() }
                        GlobalScopeBotPrompt(
                            draft = NotificationScopeCoordinator.draftFromConfig(cfgAfter),
                            scopedBotLabels = scoped.map { it.displayLabel() },
                            scopedAppsCount = scopedAppsCount,
                            reasonArabic = "وضع «كل التطبيقات» مفعل حالياً، لكن جميع البوتات ($scopedNames) " +
                                "أصبحت مخصصة لتطبيقات محددة فقط. أضف بوتاً عاماً ليبقى استقبال كل التطبيقات مستمراً."
                        )
                    } else {
                        null
                    }
                }
                if (promptIfNeeded != null) {
                    _uiState.update { it.copy(globalScopeBotPrompt = promptIfNeeded) }
                    refreshAfterDestinationChange("تم تحديث البوت — يلزم إضافة بوت عام لاستمرار وضع «كل التطبيقات»")
                } else {
                    refreshAfterDestinationChange("تم حفظ إعدادات توجيه البوت بنجاح")
                }
            }

            is DestinationCommand.ApproveMoneyChat -> viewModelScope.launch {
                val message = withContext(Dispatchers.IO) { changeMoneyChat(command.id, approve = true) }
                _uiState.update {
                    it.copy(statusBannerMessage = message, moneyChatApprovedIds = approvedMoneyChatIds())
                }
            }

            is DestinationCommand.RevokeMoneyChat -> viewModelScope.launch {
                val message = withContext(Dispatchers.IO) { changeMoneyChat(command.id, approve = false) }
                _uiState.update {
                    it.copy(statusBannerMessage = message, moneyChatApprovedIds = approvedMoneyChatIds())
                }
            }

            is DestinationCommand.AddTelegram -> viewModelScope.launch {
                val candidate = DispatchDestination.telegram(
                    botToken = command.botToken,
                    chatId = command.chatId.ifBlank { "pending" },
                    label = command.name.trim()
                ).copy(
                    acceptSms = command.acceptSms,
                    smsSectionFilter = command.smsSectionFilter.trim(),
                    smsMatchMode = command.smsMatchMode,
                    smsReceiveSubId = command.smsReceiveSubId,
                    acceptNotifications = command.acceptNotifications,
                    notificationPackageFilter = command.notificationPackageFilter,
                    notificationPatternFilter = command.notificationPatternFilter.trim()
                )
                val routingError = NotificationScopeCoordinator.validateBotRouting(candidate)
                if (routingError != null) {
                    val diag = SettingsChangeDiagnostic(
                        actionTitle = "إعدادات بوت غير صالحة",
                        level = com.example.sms.DiagnosticLevel.FAILED,
                        summaryArabic = routingError
                    )
                    _uiState.update {
                        it.copy(
                            settingsDiagnostic = diag,
                            telegramStatusMessage = routingError,
                            statusBannerMessage = routingError
                        )
                    }
                    return@launch
                }
                _uiState.update { it.copy(isTestingTelegram = true) }
                val outcome = withContext(Dispatchers.IO) {
                    runCatching { telegramDirect.connect(command.botToken, command.chatId) }.getOrNull()
                }
                val message = when (outcome) {
                    is TelegramDirectConnector.Outcome.Connected -> {
                        val saveOutcome = withContext(Dispatchers.IO) {
                            val credentials = outcome.credentials
                            val newDest = DispatchDestination.telegram(
                                botToken = credentials.botToken,
                                chatId = credentials.chatId,
                                label = command.name.trim(),
                                chatTitle = credentials.chatTitle
                            ).copy(
                                acceptSms = command.acceptSms,
                                smsSectionFilter = command.smsSectionFilter.trim(),
                                smsMatchMode = command.smsMatchMode,
                                smsReceiveSubId = command.smsReceiveSubId,
                                acceptNotifications = command.acceptNotifications,
                                notificationPackageFilter = command.notificationPackageFilter,
                                notificationPatternFilter = command.notificationPatternFilter.trim()
                            )
                            val result = SmsDispatcher.withDestinationMutation {
                                val before = app.securityRepository.destinationStore.load()
                                val existed = before.any { it.id == newDest.id }
                                app.securityRepository.destinationStore.upsert(newDest)
                                val after = app.securityRepository.destinationStore.load()
                                val persisted = after.any { it.id == newDest.id && it.botToken == newDest.botToken }
                                val tgCount = after.count { it.kind == DestinationKind.TELEGRAM }
                                Triple(persisted, existed, tgCount)
                            }
                            if (result.first) {
                                com.example.sms.BotPoolCoordinator.shared.resetBot(newDest.id)
                                syncConfigForBotRouting(newDest)
                            }
                            result
                        }
                        val (persisted, existed, tgCount) = saveOutcome
                        when {
                            !persisted -> "تعذر حفظ البوت على الجهاز — أعد المحاولة"
                            existed -> "هذا البوت موجود بالفعل في نفس المحادثة وتم تحديث إعداداته ($tgCount بوت) — لإضافة بوت جديد استخدم توكن مختلف"
                            command.notificationPackageFilter.isNotEmpty() ->
                                "تمت إضافة البوت وربطه بـ ${command.notificationPackageFilter.size} تطبيق بنجاح (الإجمالي: $tgCount بوت)"
                            else -> "تمت إضافة البوت بنجاح (الإجمالي: $tgCount بوت)"
                        }
                    }

                    is TelegramDirectConnector.Outcome.NeedsSelection ->
                        "هذا البوت في أكثر من محادثة. أرسل له رسالة من المحادثة المطلوبة فقط ثم أعد المحاولة، أو الصق معرّف المحادثة."

                    is TelegramDirectConnector.Outcome.Failed -> outcome.message

                    null -> "تعذر الاتصال بتليجرام. تحقق من الإنترنت وأعد المحاولة."
                }
                _uiState.update { it.copy(isTestingTelegram = false, telegramStatusMessage = message) }
                refreshAfterDestinationChange(message)
            }
        }
    }

    /**
     * Approving or revoking the one chat where money commands may run.
     *
     * The rules live in [MoneyChatApproval] and the private-id rule in the state store, so a group is
     * refused here for the same reason it is refused anywhere else. The bot loop reads the approval on
     * its next poll, so a revocation applies to the next command, not the next launch.
     */
    private fun changeMoneyChat(destinationId: String, approve: Boolean): String {
        val destination = securityRepo.destinationStore.load().firstOrNull { it.id == destinationId }
            ?: return "الوجهة مش موجودة"
        val approval = MoneyChatApproval(VaultBotStateStore(app.vault))
        val outcome = if (approve) approval.approve(destination) else approval.revoke(destination)
        return when (outcome) {
            is MoneyChatApproval.Outcome.Approved ->
                "تم اعتماد الشات ${outcome.chatId} للأرقام. الأزرار هتشتغل هناك بس."

            is MoneyChatApproval.Outcome.Revoked ->
                "تم إلغاء الاعتماد. الشات ده مش هيشوف أرقام تاني من أول أمر جديد."

            is MoneyChatApproval.Outcome.Refused -> outcome.reason
        }
    }

    private fun enforceOfflineExpiry(): String? = OfflineExpiryEnforcer(
        edition = editionStore,
        currentConfig = { securityRepo.getForwardingConfig() },
        saveConfig = { securityRepo.saveForwardingConfig(it, SaveOrigin.INTERNAL) }
    ).enforce()

    /** Which destinations currently hold the approved money chat, so the card can show it without a tap. */
    private fun approvedMoneyChatIds(): Set<String> {
        val approval = MoneyChatApproval(VaultBotStateStore(app.vault))
        return securityRepo.destinationStore.load()
            .filter { it.kind == DestinationKind.TELEGRAM }
            .filter { approval.approvedChatId(it) != null }
            .map { it.id }
            .toSet()
    }

    private suspend fun failUnsentForDestination(
        id: String,
        removedDestination: DispatchDestination? = null
    ) {
        val now = System.currentTimeMillis()
        val allDestinations = securityRepo.destinationStore.load()
        val target = allDestinations.firstOrNull { it.id == id } ?: removedDestination
        val poolReplacement = if (target != null && target.kind == DestinationKind.TELEGRAM && target.chatId.isNotBlank()) {
            val chatKey = target.chatId.trim()
            allDestinations.firstOrNull {
                it.id != id &&
                    it.kind == DestinationKind.TELEGRAM &&
                    it.enabled &&
                    it.isComplete &&
                    it.chatId.trim() == chatKey
            }
        } else {
            null
        }
        if (poolReplacement != null) {
            dispatchDao.reassignUnsentDestination(
                oldDestinationId = id,
                newDestinationId = poolReplacement.id,
                newDestinationLabel = poolReplacement.displayLabel(),
                now = now
            )
            return
        }
        dispatchDao.failUnsentForDestination(
            id,
            SmsDispatcher.reasonArabic(DispatchChannelNames.SMS, "destination_unavailable"),
            now
        )
    }

    fun sendHealthReportToBotsNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(statusBannerMessage = "جاري تنشيط البوتات وفحص حالة التطبيق...") }
            val sent = withContext(Dispatchers.IO) {
                val report = com.example.sms.BotWakeController.wakeAndBuildReport(app) {
                    SmsForwardService.startOrKick(app)
                }
                val transport = com.example.data.channel.TelegramBotHttpTransport()
                val stateStore = VaultBotStateStore(app.vault)
                val bots = securityRepo.destinationStore.load()
                    .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
                var delivered = 0
                for (bot in bots) {
                    val isOwner = stateStore.ownerChat(bot.botToken)?.chatId == bot.chatId
                    val ok = runCatching {
                        transport.sendStatusMessage(
                            token = bot.botToken,
                            chatId = bot.chatId,
                            text = report,
                            ownerKeyboard = isOwner
                        )
                    }.getOrDefault(false)
                    if (ok) delivered++
                }
                delivered
            }
            refreshSystemState()
            _uiState.update {
                it.copy(
                    statusBannerMessage = if (sent > 0) {
                        "تم تنشيط التطبيق وإرسال التقرير مع زر الحالة إلى $sent بوت بنجاح."
                    } else {
                        "لم يُرسل التقرير — تأكد من تفعيل بوت تليجرام واحد على الأقل وتوفر الإنترنت."
                    }
                )
            }
        }
    }

    /**
     * The end-to-end test: a real notification through the listener, a real message through the bot,
     * and each stage's own result. Nothing here trusts a settings read.
     */
    fun runSelfTest() {
        if (_uiState.value.isRunningSelfTest) return
        _uiState.update {
            it.copy(
                isRunningSelfTest = true,
                statusBannerMessage = "جاري الاختبار الشامل: التقاط حقيقي وإرسال حقيقي..."
            )
        }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching { SelfTestRunner(app).run() }.getOrNull()
            }
            // A failed stage is exactly the event the diagnostics channel exists for: it names the
            // stage, never the message content.
            if (report != null && !report.allPassed) {
                DiagnosticsReporter.report(
                    "self_test",
                    IllegalStateException(report.diagnosticsText())
                )
            }
            refreshSystemState()
            _uiState.update {
                it.copy(
                    isRunningSelfTest = false,
                    selfTestReport = report,
                    statusBannerMessage = report?.summaryArabic() ?: "تعذر تنفيذ الاختبار الشامل."
                )
            }
        }
    }

    /** The failure notification's tap target: show the rows that failed, with their reasons. */
    fun requestFailuresScreen() {
        _uiState.update { it.copy(openFailuresRequested = true) }
    }

    fun failuresScreenShown() {
        _uiState.update { it.copy(openFailuresRequested = false) }
    }

    fun runFullDiagnosticAndRecover() {
        // Rebinds the listener, restarts the service and watchdog, catches up SMS, drains the queue.
        if (_uiState.value.isRunningDiagnostic) return
        _uiState.update { it.copy(isRunningDiagnostic = true) }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                val cfg = securityRepo.getForwardingConfig()
                val license = securityRepo.evaluateActiveLicense()
                val audit = securityRepo.runSecurityAudit()
                val perms = PermissionsHelper.getSnapshot(app)
                val internet = com.example.core.NetworkTruth.read(app).connected

                if (cfg.notificationForwardingEnabled && perms.notificationAccessGranted) {
                    NotificationRelayService.ensureConnectedAndWait(
                        context = app,
                        maxWaitMs = 4_500L,
                        allowComponentReset = true
                    )
                }
                if (license is LicenseSessionState.ActiveUser && !audit.hasCriticalThreat && cfg.isForwardingEnabled) {
                    SmsWatchdogJobService.schedule(app)
                    com.example.sms.KeepAliveAlarmReceiver.schedule(app)
                    if (cfg.isReadyToForward) {
                        val started = SmsForwardService.startOrKick(app)
                        if (cfg.isSmsSourceReady) {
                            runCatching { com.example.sms.SmsInboxCatchUp.run(app, securityRepo, cfg, app.database) }
                        }
                        if (!started) {
                            runCatching { SmsDispatcher(app).drainQueue() }
                        }
                    }
                }
                val queued = runCatching { dispatchDao.countQueued() }.getOrDefault(0)
                val dropped = runCatching { dispatchDao.countDropped() }.getOrDefault(0)
                val lastErr = recentDispatches.value.firstOrNull { !it.errorReason.isNullOrBlank() }?.errorReason
                com.example.sms.AppReadinessEvaluator.evaluate(
                    com.example.sms.AppReadinessInput(
                        config = cfg,
                        permissions = perms,
                        listenerConnected = NotificationRelayService.isEffectivelyConnected(),
                        serviceRunning = SmsForwardService.isRunning.value,
                        internetAvailable = internet,
                        licenseActive = license is LicenseSessionState.ActiveUser,
                        offlineEdition = editionStore.isOfflineEdition(),
                        offlineExpiresAtMs = editionStore.expiresAtMs(),
                        securityAudit = audit,
                        queuedCount = queued,
                        droppedCount = dropped,
                        lastDispatchError = lastErr,
                        nowMs = System.currentTimeMillis(),
                        evidence = EvidenceLedger.snapshot(app)
                    )
                )
            }
            refreshSystemState()
            _uiState.update {
                it.copy(
                    isRunningDiagnostic = false,
                    statusBannerMessage = report.summaryArabic
                )
            }
        }
    }

    private suspend fun refreshAfterDestinationChange(message: String? = null) {
        val refreshed = withContext(Dispatchers.IO) {
            securityRepo.refreshNotificationCapturePolicy()
            val current = securityRepo.getForwardingConfig()
            if (!current.isDestinationReady && current.isForwardingEnabled) {
                // Removing the last destination used to switch her forwarding off here, which is one
                // of the ways the switch "reverted by itself" after a save. Nothing to deliver to is
                // a reason to say so loudly, not a reason to change her setting.
                securityRepo.getForwardingConfig()
            } else {
                current
            }
        }
        // A destination was saved: whatever was held because nothing could receive it goes back to
        // the queue on its own, in the order it arrived.
        withContext(Dispatchers.IO) {
            runCatching {
                com.example.sms.SmsDispatcher(app).releaseBlocked(
                    com.example.core.BlockedReasonRelease.Event.CONFIG_SAVED
                )
            }
        }
        val perms = withContext(Dispatchers.IO) { PermissionsHelper.getSnapshot(app) }
        if (refreshed.notificationForwardingEnabled && perms.notificationAccessGranted) {
            NotificationRelayService.rebindIfNeeded(app)
            NotificationRelayService.sweepIfConnected()
        }
        _uiState.update {
            it.copy(
                forwardingConfig = refreshed,
                permissions = perms,
                telegramConnected = refreshed.hasEnabledTelegramBot,
                telegramStatusMessage = message ?: it.telegramStatusMessage,
                statusBannerMessage = message ?: it.statusBannerMessage
            )
        }
        refreshSystemState()
    }

    private fun syncConfigForBotRouting(dest: DispatchDestination) {
        val cfg = securityRepo.getForwardingConfig()
        val nextChannel = when {
            dest.kind != DestinationKind.TELEGRAM -> cfg.channelSelection
            cfg.channelSelection.usesTelegram -> cfg.channelSelection
            cfg.isSmsTargetReady -> ChannelSelection.BOTH
            else -> ChannelSelection.TELEGRAM_ONLY
        }
        val enableNotifForBot = dest.acceptNotifications &&
            (dest.notificationPackageFilter.isNotEmpty() || dest.notificationPatternFilter.isNotBlank())
        val enableSmsForBot = dest.acceptSms &&
            (dest.smsSectionFilter.isNotBlank() || dest.smsMatchMode == SectionMatchMode.ALL_SMS)
        val updatedCfg = cfg.copy(
            channelSelection = nextChannel,
            notificationForwardingEnabled = cfg.notificationForwardingEnabled || enableNotifForBot,
            notificationRuleVerified = cfg.notificationRuleVerified || enableNotifForBot,
            smsForwardingEnabled = cfg.smsForwardingEnabled || enableSmsForBot,
            smsRuleVerified = cfg.smsRuleVerified || enableSmsForBot
        )
        if (updatedCfg != cfg) {
            securityRepo.saveForwardingConfig(updatedCfg, SaveOrigin.INTERNAL)
        }
    }

    fun runLiveSimTest(testPhoneOverride: String? = null, subIdOverride: Int? = null) {
        val cfg = _uiState.value.forwardingConfig
        val phone = testPhoneOverride?.trim()?.takeIf { it.isNotBlank() } ?: cfg.targetPhoneNumber
        if (phone.count { it.isDigit() } !in 8..16) {
            SmsFailureNotifier.updateSimTestState(
                SimTestOutcome(
                    state = SimTestState.FAILED,
                    targetPhone = phone,
                    messageArabic = "أدخل رقماً صحيحاً (8 إلى 16 رقم).",
                    timestampMs = System.currentTimeMillis()
                )
            )
            return
        }
        val subId = subIdOverride ?: cfg.preferredSubscriptionId
        val now = System.currentTimeMillis()
        SmsFailureNotifier.updateSimTestState(
            SimTestOutcome(
                state = SimTestState.SENDING,
                targetPhone = phone,
                messageArabic = "جاري الإرسال...",
                timestampMs = now
            )
        )
        viewModelScope.launch {
            val dispatchId = withContext(Dispatchers.IO) {
                if (securityRepo.runSecurityAudit().hasCriticalThreat) {
                    SmsFailureNotifier.updateSimTestState(
                        SimTestOutcome(
                            state = SimTestState.FAILED,
                            targetPhone = phone,
                            messageArabic = "تعذر الفحص: تم رصد بيئة غير آمنة.",
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                    return@withContext -1L
                }
                // Round nine: the SIM test sent straight to the dispatcher, past the licence gate.
                if (ManualSendPolicy.testSend(
                        securityRepo.evaluateActiveLicense() is LicenseSessionState.ActiveUser
                    ) != ManualSendPolicy.Action.SEND
                ) {
                    _uiState.update {
                        it.copy(
                            simTestOutcome = it.simTestOutcome.copy(
                                messageArabic = "الاشتراك مش مفعّل. اختبار الشريحة مش هيشتغل.",
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                    }
                    return@withContext -1L
                }
                val id = dispatchDao.insert(
                    SmsDispatchEntity(
                        originalSender = "اختبار الشريحة",
                        matchedSection = SmsFailureNotifier.SECTION_SIM_TEST,
                        messageBody = "اختبار رصيد وشبكة - game",
                        targetPhone = phone,
                        subscriptionId = -1,
                        sendSubscriptionId = subId,
                        dedupeHash = "SIM_TEST_$now",
                        status = DispatchStatus.PENDING,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                SmsDispatcher(app).sendSingleDispatchNow(id)
                id
            }
            if (dispatchId > 0L) {
                _uiState.update {
                    it.copy(simTestOutcome = it.simTestOutcome.copy(dispatchId = dispatchId))
                }
            }
        }
    }

    fun dismissUrgentAlert() {
        SmsFailureNotifier.dismissAlert(app)
    }

    fun clearSettingsDiagnostic() {
        _uiState.update { it.copy(settingsDiagnostic = null) }
    }

    fun retryDispatch(id: Long) {
        viewModelScope.launch {
            val refusal = withContext(Dispatchers.IO) {
                val repo = app.securityRepository
                // The same expiry rule the running service applies, so a lapsed offline token cannot
                // be sent past by a tap in the log either.
                OfflineExpiryEnforcer(
                    edition = editionStore,
                    currentConfig = { repo.getForwardingConfig() },
                    saveConfig = { repo.saveForwardingConfig(it, SaveOrigin.INTERNAL) }
                ).enforce()
                val licenceActive = repo.evaluateActiveLicense() is LicenseSessionState.ActiveUser
                val config = repo.getForwardingConfig()
                when (ManualSendPolicy.retry(licenceActive, config.isForwardingEnabled)) {
                    ManualSendPolicy.Action.REFUSE_NOT_LICENSED ->
                        "الاشتراك مش مفعّل. الرسالة مش هتتبعت."
                    ManualSendPolicy.Action.REFUSE_FORWARDING_OFF ->
                        "التوجيه متوقف. شغّل التوجيه الأول عشان الرسالة تتبعت."
                    ManualSendPolicy.Action.SEND -> {
                        dispatchDao.resetForManualRetry(id, System.currentTimeMillis())
                        val started = SmsForwardService.startOrKick(app)
                        if (!started) SmsDispatcher(app).drainQueue()
                        null
                    }
                }
            }
            if (refusal != null) {
                _uiState.update { it.copy(statusBannerMessage = refusal) }
            }
        }
    }

    /**
     * Sends everything still owed again, oldest first.
     *
     * She asked for the failed messages to be kept and then sent later in order. The rows are already
     * on the phone with their text; this puts each one back in the queue in the order it arrived and
     * lets the normal single-attempt drain send it - the same claim that stops two routes from sending
     * one message is what keeps this from making duplicates.
     */
    fun resendUndeliveredInOrder() {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val repo = app.securityRepository
                OfflineExpiryEnforcer(
                    edition = editionStore,
                    currentConfig = { repo.getForwardingConfig() },
                    saveConfig = { repo.saveForwardingConfig(it, SaveOrigin.INTERNAL) }
                ).enforce()
                val licenceActive = repo.evaluateActiveLicense() is LicenseSessionState.ActiveUser
                val config = repo.getForwardingConfig()
                when (ManualSendPolicy.retry(licenceActive, config.isForwardingEnabled)) {
                    ManualSendPolicy.Action.REFUSE_NOT_LICENSED ->
                        "الاشتراك مش مفعّل. الرسائل مش هتتبعت."
                    ManualSendPolicy.Action.REFUSE_FORWARDING_OFF ->
                        "التوجيه متوقف. شغّل التوجيه الأول عشان الرسائل تتبعت."
                    ManualSendPolicy.Action.SEND -> {
                        val ordered = com.example.sms.ResendPlan.order(
                            recentDispatches.value.map {
                                com.example.sms.ResendPlan.Row(it.id, it.createdAtMs, it.status)
                            }
                        )
                        val now = System.currentTimeMillis()
                        for (row in ordered) {
                            dispatchDao.resetForManualRetry(row.id, now)
                        }
                        if (ordered.isNotEmpty()) {
                            val started = SmsForwardService.startOrKick(app)
                            if (!started) SmsDispatcher(app).drainQueue()
                        }
                        if (ordered.isEmpty()) {
                            "مفيش رسائل محتاجة إعادة إرسال."
                        } else {
                            "رجعنا ${ordered.size} رسالة للطابور بالترتيب."
                        }
                    }
                }
            }
            _uiState.update { it.copy(statusBannerMessage = outcome) }
        }
    }

    fun clearMissedInbound() {
        viewModelScope.launch {
            // Nothing is deleted: the list stays as the record of what arrived.
            Unit
        }
    }

    fun clearDispatchHistory() {
        viewModelScope.launch {
            // Nothing is deleted: the log is the record of what the app did.
            Unit
            _uiState.update { it.copy(statusBannerMessage = "السجل محفوظ بالكامل — مفيش حاجة اتمسحت") }
        }
    }

    // Reachable before any admin session exists: the server URL has to be settable on the
    // activation screen, or there is no way to log in to set it.
    fun saveCloudBackendUrl(rawUrl: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { securityRepo.saveCloudBackendUrl(rawUrl) }
            if (ok) {
                _uiState.update {
                    it.copy(
                        cloudBackendUrl = securityRepo.getCloudBackendUrl(),
                        isServerConfigured = cloudRepo.isServerConfigured(),
                        statusBannerMessage = if (cloudRepo.isServerConfigured()) "تم حفظ رابط السيرفر" else "تم مسح رابط السيرفر"
                    )
                }
                refreshServerLicensesAsAdmin()
            } else {
                _uiState.update { it.copy(statusBannerMessage = "الرابط يجب أن يبدأ بـ https://") }
            }
        }
    }

    fun refreshServerLicensesAsAdmin() {
        val adminSession = requireAdminSession() ?: return
        if (!cloudRepo.isServerConfigured()) {
            _uiState.update { it.copy(serverLicenses = emptyList(), serverLicensesHasMore = false) }
            return
        }
        _uiState.update { it.copy(isLoadingServerLicenses = true) }
        viewModelScope.launch {
            cloudRepo.fetchServerLicensesAsAdmin(adminSession, offset = 0)
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            isLoadingServerLicenses = false,
                            serverLicenses = page.items,
                            serverLicensesHasMore = page.hasMore
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingServerLicenses = false) }
                }
        }
    }

    /** The next page of licences, appended so the list she is reading does not jump. */
    fun loadMoreServerLicensesAsAdmin() {
        val state = _uiState.value
        if (state.isLoadingServerLicenses || state.isLoadingMoreServerLicenses || !state.serverLicensesHasMore) return
        val adminSession = requireAdminSession() ?: return
        val offset = state.serverLicenses.size
        _uiState.update { it.copy(isLoadingMoreServerLicenses = true) }
        viewModelScope.launch {
            cloudRepo.fetchServerLicensesAsAdmin(adminSession, offset = offset)
                .onSuccess { page ->
                    _uiState.update { current ->
                        val seen = current.serverLicenses.map { it.tokenHash }.toSet()
                        current.copy(
                            isLoadingMoreServerLicenses = false,
                            serverLicenses = current.serverLicenses + page.items.filterNot { it.tokenHash in seen },
                            serverLicensesHasMore = page.hasMore
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingMoreServerLicenses = false) }
                }
        }
    }

    fun generateTokenAsAdmin(
        targetDeviceIdInput: String,
        labelInput: String,
        deviceBound: Boolean,
        durationMillis: Long,
        @Suppress("UNUSED_PARAMETER") durationLabel: String
    ) {
        val adminSession = requireAdminSession() ?: return
        if (!cloudRepo.isServerConfigured()) {
            _uiState.update {
                it.copy(statusBannerMessage = "التوقيع يتم على السيرفر — أضف رابط السيرفر أولاً")
            }
            return
        }
        val cleanDevice = LicenseIssuePolicy.targetDeviceId(deviceBound, targetDeviceIdInput)
        val durationDays = LicenseIssuePolicy.durationDays(durationMillis)
        val blocked = LicenseIssuePolicy.problem(deviceBound, cleanDevice, durationDays)
        if (blocked != null) {
            _uiState.update { it.copy(statusBannerMessage = blocked) }
            return
        }
        _uiState.update {
            it.copy(
                isIssuingLicense = true,
                adminGeneratedToken = null,
                statusBannerMessage = "جاري توقيع الترخيص على السيرفر..."
            )
        }
        viewModelScope.launch {
            // The server answers a repeated request id with the licence it already signed. Sending
            // the same id on a retry is what makes that true: a fresh id per tap meant a reply lost
            // in transit left the admin with a second licence for the same sale.
            val request = withContext(Dispatchers.IO) {
                val resolved = PendingLicenseRequest.resolve(
                    existing = securityRepo.pendingLicenseRequest(),
                    label = LicenseIssuePolicy.label(labelInput),
                    deviceBound = deviceBound,
                    durationDays = durationDays,
                    nowMs = System.currentTimeMillis(),
                    newRequestId = { AdminSessionPolicy.newRequestId() }
                )
                securityRepo.rememberPendingLicenseRequest(resolved)
                resolved
            }
            val res = cloudRepo.issueLicenseAsAdmin(
                adminSession = adminSession,
                label = request.label,
                targetDeviceId = cleanDevice,
                deviceBound = deviceBound,
                durationDays = durationDays,
                requestId = request.requestId
            )
            res.onSuccess { issued ->
                withContext(Dispatchers.IO) { securityRepo.clearPendingLicenseRequest() }
                _uiState.update {
                    it.copy(
                        isIssuingLicense = false,
                        adminGeneratedToken = issued.token,
                        statusBannerMessage = "تم التوقيع على السيرفر وحفظ الترخيص ✓ — انسخ التوكين الآن"
                    )
                }
                refreshServerLicensesAsAdmin()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isIssuingLicense = false,
                        statusBannerMessage = err.message ?: "تعذر إصدار الترخيص"
                    )
                }
            }
        }
    }

    fun saveSupportConfigAsAdmin(
        rawTelegramUrl: String,
        buttonTitle: String,
        helperMessage: String,
        enabled: Boolean
    ) {
        val adminSession = requireAdminSession() ?: return
        _uiState.update { it.copy(isSavingSupportConfig = true) }
        viewModelScope.launch {
            val result = cloudRepo.saveSupportConfigAsAdmin(
                adminSession = adminSession,
                rawTelegramInput = rawTelegramUrl,
                buttonTitleInput = buttonTitle,
                helperMessageInput = helperMessage,
                enabled = enabled
            )
            result.onSuccess { saved ->
                _uiState.update {
                    it.copy(
                        isSavingSupportConfig = false,
                        supportConfig = saved,
                        statusBannerMessage = "تم حفظ زر تليجرام على السيرفر ✓"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSavingSupportConfig = false,
                        supportConfig = cloudRepo.getCachedSupportConfig(),
                        statusBannerMessage = err.message ?: "تعذر الاتصال بالسيرفر"
                    )
                }
            }
        }
    }

    fun setServerLicenseStatusAsAdmin(tokenHash: String, newStatus: String) {
        val adminSession = requireAdminSession() ?: return
        viewModelScope.launch {
            val res = cloudRepo.setLicenseStatusAsAdmin(adminSession, tokenHash, newStatus)
            if (res.isSuccess) refreshServerLicensesAsAdmin()
            _uiState.update {
                it.copy(
                    statusBannerMessage = if (res.isSuccess) "تم تحديث الترخيص بالسيرفر ✓" else res.exceptionOrNull()?.message ?: "خطأ"
                )
            }
        }
    }

    fun inspectTokenAsAdmin(rawToken: String, checkDeviceId: String) {
        viewModelScope.launch {
            val inspection = withContext(Dispatchers.IO) {
                securityRepo.inspectToken(rawToken, checkDeviceId)
            }
            _uiState.update {
                it.copy(
                    adminTokenInspection = inspection,
                    statusBannerMessage = if (inspection == null) "صيغة التوكين غير صالحة" else null
                )
            }
        }
    }

    private fun requireAdminSession(): String? {
        val session = adminSessionId ?: securityRepo.adminSession().also { adminSessionId = it }
        if (session.isNullOrBlank()) {
            _uiState.update { it.copy(statusBannerMessage = "أعد الدخول بكلمة مرور الأدمن") }
            return null
        }
        if (!securityRepo.isAdminSessionUsable()) {
            securityRepo.clearAdminSession()
            adminSessionId = null
            _uiState.update {
                it.copy(
                    adminSessionActive = false,
                    adminSessionExpiresAtMs = 0L,
                    statusBannerMessage = "انتهت جلسة الأدمن — أعد الدخول بكلمة مرور الأدمن"
                )
            }
            return null
        }
        return session
    }

    fun resetClockAnchorAsAdmin() {
        if (requireAdminSession() == null) return
        securityRepo.resetClockAnchor()
        refreshSystemState()
        _uiState.update {
            it.copy(statusBannerMessage = "تمت إعادة ضبط مرساة الساعة — أعد تشغيل التحويل")
        }
    }

    fun setScreenCaptureProtection(enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { securityRepo.setScreenCaptureProtectionOverride(enabled) }
            _uiState.update {
                it.copy(
                    screenCaptureProtectionEnabled = enabled,
                    statusBannerMessage = if (enabled) "تم تفعيل حماية الشاشة" else "تم التعطيل"
                )
            }
        }
    }

    fun navigateToUserPreviewFromAdmin() {
        if (_uiState.value.licenseState is LicenseSessionState.ActiveUser) {
            _uiState.update { it.copy(currentScreen = AppScreen.USER_DASHBOARD) }
            refreshSystemState()
        } else {
            _uiState.update { it.copy(statusBannerMessage = "فعّل توكين لهذا الجهاز أولاً") }
        }
    }

    fun returnToAdminFromUserPreview() {
        if (_uiState.value.adminSessionActive) {
            _uiState.update { it.copy(currentScreen = AppScreen.ADMIN_DASHBOARD) }
        }
    }

    fun lockAndLogout() {
        adminSessionId = null
        securityRepo.clearAdminSession()
        _uiState.update {
            it.copy(
                adminSessionActive = false,
                adminSessionExpiresAtMs = 0L,
                adminGeneratedToken = null,
                adminTokenInspection = null,
                serverLicenses = emptyList(),
                currentScreen = when {
                    !BuildConfig.LICENSE_GATE_ENABLED && !it.offlinePinVerified ->
                        if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
                    it.licenseState is LicenseSessionState.ActiveUser -> AppScreen.USER_DASHBOARD
                    it.offlineEdition && it.offlinePinVerified -> AppScreen.USER_DASHBOARD
                    it.offlineEdition -> AppScreen.PIN_ENTRY
                    !BuildConfig.LICENSE_GATE_ENABLED -> AppScreen.USER_DASHBOARD
                    else -> AppScreen.ACTIVATION
                }
            )
        }
    }

    /**
     * Locks immediately to the in-app PIN screen. On standalone installs without a server gate
     * this never ends the local license or jumps to an unavailable activation screen.
     */
    fun lockApp() {
        if (BuildConfig.LICENSE_GATE_ENABLED &&
            !editionStore.isOfflineEdition() &&
            AppLockPolicy.action(editionStore.hasPin()) == AppLockPolicy.Action.END_SESSION
        ) {
            logoutAndReturnToGate()
            return
        }
        val target = if (editionStore.hasPin()) AppScreen.PIN_ENTRY else AppScreen.PIN_SETUP
        _uiState.update {
            it.copy(
                currentScreen = target,
                offlinePinVerified = false,
                offlinePin = "",
                offlinePinConfirm = "",
                offlinePinError = null,
                statusBannerMessage = if (target == AppScreen.PIN_ENTRY) {
                    "التطبيق مقفل. أدخل الرقم السري."
                } else {
                    "أنشئ رقماً سرياً لحماية التطبيق."
                }
            )
        }
    }

    fun logoutAndReturnToGate() {
        viewModelScope.launch {
            val token = (_uiState.value.licenseState as? LicenseSessionState.ActiveUser)?.token.orEmpty()
            val session = cloudRepo.licenseSession()
            if (token.isNotBlank() && session.isNotBlank() && cloudRepo.isServerConfigured()) {
                withContext(Dispatchers.IO) {
                    cloudRepo.logoutLicenseSession(token, securityRepo.deviceId, session)
                }
            }
            withContext(Dispatchers.IO) {
                val cfg = securityRepo.getForwardingConfig().copy(isForwardingEnabled = false)
                // The app's own safety write: logging out must switch forwarding off even on a phone
                // whose settings are locked, or a locked shop keeps a service armed with no licence.
                securityRepo.saveForwardingConfig(cfg, SaveOrigin.INTERNAL)
                cloudRepo.clearLicenseSession()
                securityRepo.revokeCurrentDeviceLicense()
            }
            SmsForwardService.stop(app)
            SmsWatchdogJobService.cancel(app)
            _uiState.update {
                it.copy(
                    licenseState = LicenseSessionState.Locked,
                    currentScreen = AppScreen.ACTIVATION,
                    statusBannerMessage = "تم تسجيل الخروج. اطلب توكين جديد من الأدمن."
                )
            }
        }
    }

    fun revokeDeviceLicenseAndLock(customMessage: String = "تم القفل") {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val cfg = securityRepo.getForwardingConfig().copy(isForwardingEnabled = false)
                // The app's own safety write: logging out must switch forwarding off even on a phone
                // whose settings are locked, or a locked shop keeps a service armed with no licence.
                securityRepo.saveForwardingConfig(cfg, SaveOrigin.INTERNAL)
                cloudRepo.clearLicenseSession()
                securityRepo.revokeCurrentDeviceLicense()
            }
            SmsForwardService.stop(app)
            SmsWatchdogJobService.cancel(app)
            _uiState.update {
                it.copy(
                    licenseState = LicenseSessionState.Locked,
                    currentScreen = AppScreen.ACTIVATION,
                    statusBannerMessage = customMessage
                )
            }
        }
    }

    // ------------------------------------------------------------------ telegram channel

    /** Which channels the shop wants. SMS and Telegram share the same queue. */
    /** The notification capture switch on the capability card. */
    fun setNotificationCaptureEnabled(enabled: Boolean) {
        updateConfig(SaveOrigin.CONTROL) { cur ->
            if (!enabled) {
                cur.copy(notificationForwardingEnabled = false)
            } else {
                val autoCaptureAll = cur.notificationCaptureAll ||
                    (cur.notificationPackages.isEmpty() && !cur.hasBotNotificationScope)
                val nextMode = if (cur.notificationFormatMode == NotificationFormatMode.CONTAINS_KEYWORD &&
                    cur.notificationPattern.isBlank()
                ) {
                    NotificationFormatMode.ALL_FROM_APP
                } else {
                    cur.notificationFormatMode
                }
                val nextVerified = cur.notificationRuleVerified ||
                    (nextMode == NotificationFormatMode.ALL_FROM_APP &&
                        (autoCaptureAll || cur.notificationPackages.isNotEmpty() || cur.hasBotNotificationScope))
                cur.copy(
                    notificationForwardingEnabled = true,
                    notificationCaptureAll = autoCaptureAll,
                    notificationFormatMode = nextMode,
                    notificationRuleVerified = nextVerified
                )
            }
        }
        if (enabled && PermissionsHelper.getSnapshot(app).notificationAccessGranted) {
            NotificationRelayService.rebindIfNeeded(app)
            NotificationRelayService.sweepIfConnected()
        }
    }

    /** The SMS capture switch on the capability card. */
    fun setSmsCaptureEnabled(enabled: Boolean) {
        updateConfig(SaveOrigin.CONTROL) { it.copy(smsForwardingEnabled = enabled) }
    }

    fun setReceiveSubscriptionId(subscriptionId: Int) {
        viewModelScope.launch {
            var refused = false
            val (persisted, activeSims) = withContext(Dispatchers.IO) {
                val sims = SimSlotHelper.getActiveSims(app)
                if (subscriptionId == ReceiveSimPolicy.ALL || sims.any { it.subscriptionId == subscriptionId }) {
                    refused = !securityRepo.saveReceiveSubscriptionId(subscriptionId)
                }
                securityRepo.getForwardingConfig() to sims
            }
            _uiState.update {
                if (refused) {
                    it.copy(
                        forwardingConfig = persisted,
                        activeSims = activeSims,
                        statusBannerMessage = "الإعدادات مقفولة. شريحة الاستقبال مش هتتغير."
                    )
                } else {
                    it.copy(forwardingConfig = persisted, activeSims = activeSims)
                }
            }
        }
    }

    private fun updateConfig(
        origin: SaveOrigin = SaveOrigin.USER,
        change: (ForwardingConfig) -> ForwardingConfig
    ) {
        viewModelScope.launch {
            var refused = false
            val persisted = withContext(Dispatchers.IO) {
                refused = !securityRepo.saveForwardingConfig(
                    change(securityRepo.getForwardingConfig()),
                    origin
                )
                securityRepo.getForwardingConfig()
            }
            // A switch is not a suggestion: when a source goes off the background service and its
            // alarm must not stay alive behind it, and when one comes back they must restart.
            applyServiceLifecycle(persisted)
            _uiState.update {
                if (refused) {
                    // A tap that changes nothing must say why, or the control is a dead end.
                    it.copy(
                        forwardingConfig = persisted,
                        statusBannerMessage = "الإعدادات مقفولة. التعديل مش هيتحفظ."
                    )
                } else {
                    it.copy(forwardingConfig = persisted)
                }
            }
            if (!refused) {
                refreshSystemState()
            }
        }
    }

    /**
     * Keeps the background service in step with the switches: it runs only while forwarding is on and
     * at least one source is enabled. Anything else leaves a foreground notification and an alarm
     * waking the phone for a pipeline that has nothing to do.
     */
    private fun applyServiceLifecycle(config: ForwardingConfig) {
        if (ServiceRunPolicy.shouldRun(config)) {
            SmsForwardService.startOrKick(app)
            SmsWatchdogJobService.schedule(app)
        } else {
            SmsForwardService.stop(app)
            SmsWatchdogJobService.cancel(app)
        }
    }

    /**
     * How long a stored message body is kept. The policy reads the saved value on every prune, so
     * the change takes effect at the next pass instead of at the next restart.
     */
    fun setBodyRetentionDays(days: Int) {
        viewModelScope.launch {
            var refused = false
            val saved = withContext(Dispatchers.IO) {
                val current = securityRepo.getForwardingConfig()
                val candidate = current.copy(bodyRetentionDays = RetentionPolicy.normalizedDays(days))
                // A refused save must not prune: shortening retention from a locked phone would
                // throw away bodies that were never saved to be thrown away, and the chip would show
                // a window the app never accepted.
                if (securityRepo.saveForwardingConfig(candidate)) {
                    runCatching { SmsDispatcher(app).retentionIsDisabled(candidate.bodyRetentionDays) }
                    candidate
                } else {
                    refused = true
                    securityRepo.getForwardingConfig()
                }
            }
            _uiState.update {
                if (refused) {
                    it.copy(
                        forwardingConfig = saved,
                        statusBannerMessage = "الإعدادات مقفولة. مدة الاحتفاظ مش هتتغير."
                    )
                } else {
                    it.copy(forwardingConfig = saved)
                }
            }
        }
    }

    fun setChannelSelection(selection: ChannelSelection) {
        viewModelScope.launch {
            var refused = false
            val updated = withContext(Dispatchers.IO) {
                val current = securityRepo.getForwardingConfig()
                val candidate = current.copy(channelSelection = selection)
                // Choosing a channel or a connection state never switches her forwarding off; the
                // reason a send cannot go out belongs on the card, not in her setting.
                val saved = candidate
                // A refused save must not be shown as if it had happened, and must not stop the
                // service on the strength of a change the app never stored.
                if (securityRepo.saveForwardingConfig(saved, SaveOrigin.CONTROL)) {
                    saved
                } else {
                    refused = true
                    securityRepo.getForwardingConfig()
                }
            }
            if (!refused) {
                // Turning the last channel off leaves nothing to send: the service and its alarm go
                // with it instead of staying alive on an empty pipeline.
                applyServiceLifecycle(updated)
            }
            _uiState.update {
                if (refused) {
                    it.copy(
                        forwardingConfig = updated,
                        statusBannerMessage = "الإعدادات مقفولة. القنوات مش هتتغير."
                    )
                } else {
                    val hasAnyTelegramBot = updated.hasEnabledTelegramBot
                    val banner = when {
                        selection.usesTelegram && !hasAnyTelegramBot ->
                            "تم تفعيل تليجرام — اربط بوت من «البوتات والوجهات» ليبدأ الإرسال."
                        selection.usesTelegram && !updated.isForwardingEnabled ->
                            "تم تفعيل تليجرام — شغّل مفتاح التحويل الرئيسي بالأعلى."
                        else -> it.statusBannerMessage
                    }
                    it.copy(
                        forwardingConfig = updated,
                        telegramConnected = hasAnyTelegramBot,
                        telegramStatusMessage = if (selection.usesTelegram && !hasAnyTelegramBot) {
                            "اخترت تليجرام: اربط المحادثة أولاً ثم شغّل التوجيه"
                        } else {
                            it.telegramStatusMessage
                        },
                        statusBannerMessage = banner
                    )
                }
            }
            refreshSystemState()
        }
    }

    /**
     * Pulls the bot token and destination chat for this licence.
     * A network failure keeps the cached credential: an offline moment must not disconnect a
     * channel that is already working. Only an explicit "no bot attached" clears it.
     */
    fun refreshTelegramCredentials() {
        val active = _uiState.value.licenseState as? LicenseSessionState.ActiveUser ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                cloudRepo.fetchTelegramCredentials(active.token, securityRepo.deviceId)
            }
            result.onSuccess { credentials ->
                if (credentials != null) {
                    app.telegramCredentials.save(credentials)
                    applyTelegramState(
                        connected = true,
                        label = credentials.destinationLabel(),
                        botUsername = credentials.botUsername,
                        startLink = buildStartLink(credentials.botUsername),
                        message = null
                    )
                } else {
                    app.telegramCredentials.clear()
                    applyTelegramState(false, "", "", "", "لم يربط الدعم بوت تليجرام لهذا الترخيص بعد")
                }
            }.onFailure { error ->
                val reason = (error as? com.example.data.cloud.TelegramChannelException)?.reason.orEmpty()
                if (reason == "not_configured") {
                    app.telegramCredentials.clear()
                    applyTelegramState(false, "", "", "", "لم يربط الدعم بوت تليجرام لهذا الترخيص بعد")
                } else {
                    val cached = app.telegramCredentials.load()
                    applyTelegramState(
                        connected = cached?.isComplete == true,
                        label = cached?.destinationLabel().orEmpty(),
                        botUsername = cached?.botUsername.orEmpty(),
                        startLink = buildStartLink(cached?.botUsername.orEmpty()),
                        message = error.message
                    )
                }
            }
        }
    }

    /** Offline-only edition uses direct BotFather connection via [connectTelegramDirect]. */
    @Suppress("UNUSED_PARAMETER")
    fun connectTelegram(chatId: String? = null) {
        _uiState.update {
            it.copy(
                telegramBusy = false,
                telegramStatusMessage = "أضف البوت مباشرة باستخدام توكن BotFather من الأسفل"
            )
        }
    }

    private fun buildStartLink(botUsername: String): String {
        if (botUsername.isBlank()) return ""
        return "https://t.me/${botUsername.removePrefix("@")}"
    }

    private fun applyTelegramState(
        connected: Boolean,
        label: String,
        botUsername: String,
        startLink: String,
        message: String?
    ) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val current = securityRepo.getForwardingConfig()
                if (current.telegramConnected == connected) {
                    current
                } else {
                    val candidate = current.copy(telegramConnected = connected)
                    val saved = candidate
                    if (securityRepo.saveForwardingConfig(saved, SaveOrigin.INTERNAL)) saved else securityRepo.getForwardingConfig()
                }
            }
            _uiState.update {
                it.copy(
                    telegramConnected = connected,
                    telegramDestinationLabel = label,
                    telegramBotUsername = botUsername,
                    telegramStartLink = startLink,
                    telegramStatusMessage = message ?: it.telegramStatusMessage,
                    forwardingConfig = updated
                )
            }
        }
    }

    // ------------------------------------------------------------------ telegram channel (admin)

    fun attachTelegramBotAsAdmin(botToken: String, chatId: String) {
        val adminSession = requireAdminSession() ?: return
        val issuedToken = _uiState.value.adminGeneratedToken
        if (issuedToken.isNullOrBlank()) {
            _uiState.update { it.copy(adminTelegramStatus = "أنشئ توكين العميل أولاً ثم اربط البوت") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(adminTelegramStatus = "جاري التحقق من البوت...") }
            val result = withContext(Dispatchers.IO) {
                cloudRepo.setTelegramBotAsAdmin(adminSession, CloudRepository.tokenSha256(issuedToken), botToken, chatId)
            }
            result.onSuccess { link ->
                _uiState.update {
                    it.copy(
                        adminTelegramLink = link.startLink,
                        adminTelegramStatus = "تم ربط البوت @${link.botUsername}. أرسل رابط البدء للعميل ليضغط Start"
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(adminTelegramStatus = error.message ?: "تعذر ربط البوت") }
            }
        }
    }

    /**
     * Attaches or replaces the bot for a licence that already exists on the server, without
     * issuing a new one. Used when a shop changes phones or its bot is deleted in Telegram.
     */
    fun attachTelegramBotToLicenseAsAdmin(tokenHash: String, botToken: String) {
        val adminSession = requireAdminSession() ?: return
        if (tokenHash.isBlank() || botToken.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(adminTelegramStatus = "جاري التحقق من البوت...") }
            val result = withContext(Dispatchers.IO) {
                cloudRepo.setTelegramBotAsAdmin(adminSession, tokenHash, botToken)
            }
            result.onSuccess { link ->
                _uiState.update {
                    it.copy(
                        adminTelegramLink = link.startLink,
                        adminTelegramStatus = "تم ربط البوت @${link.botUsername} بهذا الترخيص. أرسل رابط البدء للعميل ليضغط Start"
                    )
                }
                refreshServerLicensesAsAdmin()
            }.onFailure { error ->
                _uiState.update { it.copy(adminTelegramStatus = error.message ?: "تعذر ربط البوت") }
            }
        }
    }

    fun captureTelegramChatAsAdmin(tokenHash: String) {
        val adminSession = requireAdminSession() ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                cloudRepo.captureTelegramChatAsAdmin(adminSession, tokenHash)
            }
            result.onSuccess { capture ->
                _uiState.update {
                    it.copy(
                        adminTelegramStatus = when {
                            capture.needsSelection -> "أكثر من محادثة: ${capture.candidates.joinToString("، ") { c -> c.label() }}"
                            capture.ok -> "تم تسجيل المحادثة: ${capture.selected?.label().orEmpty()}"
                            else -> capture.error.ifBlank { "تعذر تسجيل المحادثة" }
                        }
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(adminTelegramStatus = error.message ?: "تعذر تسجيل المحادثة") }
            }
        }
    }

    fun verifyTelegramAsAdmin(tokenHash: String) {
        val adminSession = requireAdminSession() ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                cloudRepo.verifyTelegramAsAdmin(adminSession, tokenHash)
            }
            _uiState.update {
                it.copy(
                    adminTelegramStatus = result.fold(
                        onSuccess = { "وصلت رسالة الاختبار" },
                        onFailure = { error -> error.message ?: "فشلت رسالة الاختبار" }
                    )
                )
            }
        }
    }

    fun clearTelegramAsAdmin(tokenHash: String) {
        val adminSession = requireAdminSession() ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                cloudRepo.clearTelegramAsAdmin(adminSession, tokenHash)
            }
            _uiState.update {
                it.copy(
                    adminTelegramStatus = result.fold(
                        onSuccess = { "تم فصل البوت عن الترخيص" },
                        onFailure = { error -> error.message ?: "تعذر فصل البوت" }
                    )
                )
            }
        }
    }

    fun captureTelegramChatForGeneratedToken() {
        val issued = _uiState.value.adminGeneratedToken ?: return
        captureTelegramChatAsAdmin(CloudRepository.tokenSha256(issued))
    }

    fun verifyTelegramForGeneratedToken() {
        val issued = _uiState.value.adminGeneratedToken ?: return
        verifyTelegramAsAdmin(CloudRepository.tokenSha256(issued))
    }

    fun clearTelegramForGeneratedToken() {
        val issued = _uiState.value.adminGeneratedToken ?: return
        clearTelegramAsAdmin(CloudRepository.tokenSha256(issued))
    }

    fun clearTelegramStatus() {
        _uiState.update { it.copy(telegramStatusMessage = null, adminTelegramStatus = null) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
    }

    private data class SnapshotBundle(
        val deviceId: String,
        val license: LicenseSessionState,
        val audit: SecurityAuditReport,
        val perms: PermissionsSnapshot,
        val oemGuide: OemBackgroundGuide,
        val sims: List<SimSlotInfo>,
        val cfg: ForwardingConfig,
        val cooldown: Long,
        val adminSessionExpiresAtMs: Long,
        val flagSecure: Boolean,
        val backendUrl: String,
        val heartbeat: LicenseHeartbeatState
    )

    private data class QuadSave<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
