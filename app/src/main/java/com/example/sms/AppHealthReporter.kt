package com.example.sms

import android.content.Context
import com.example.HisnApplication
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.channel.TelegramBotHttpTransport
import com.example.security.OfflineEditionStore
import com.example.security.OfflineExpiryPolicy
import com.example.security.SecurityAuditReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tracks real runtime health for both the offline edition and multi-bot Telegram setups.
 *
 * Pure snapshot/formatting/dedupe logic lives here so unit tests verify every error condition and
 * alert throttle without touching Android or the network.
 */
object AppHealthReporter {

    const val ERROR_REMINDER_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val PREFS_NAME = "hisn_health_alerts"
    private const val KEY_LAST_SIGNATURE = "last_signature"
    private const val KEY_LAST_SENT_AT = "last_sent_at"

    data class HealthInput(
        val config: ForwardingConfig,
        val permissions: PermissionsSnapshot,
        val listenerConnected: Boolean,
        val queuedCount: Int,
        val droppedCount: Int,
        val securityAudit: SecurityAuditReport?,
        val licenseActive: Boolean,
        val offlineEdition: Boolean,
        val offlineExpiresAtMs: Long,
        val nowMs: Long,
        val internetAvailable: Boolean = true,
        /** What the pipeline proved. Null or empty means nothing has been proven yet. */
        val evidence: EvidenceSnapshot? = null
    )

    data class HealthSnapshot(
        val isHealthy: Boolean,
        val issues: List<String>,
        val signature: String,
        val reportArabic: String,
        /** True only when capture and delivery both produced recent evidence. */
        val proven: Boolean = false
    )

    fun buildSnapshot(input: HealthInput, botLabel: String? = null): HealthSnapshot {
        val issues = mutableListOf<String>()
        val cfg = input.config
        val perms = input.permissions

        if (!input.licenseActive) {
            issues += if (input.offlineEdition) {
                "صلاحية النسخة الأوفلاين منتهية — جدّد التوكين من داخل التطبيق"
            } else {
                "الترخيص غير مفعّل أو منتهٍ"
            }
        } else if (input.offlineEdition) {
            if (input.offlineExpiresAtMs <= 0L) {
                issues += "بيانات صلاحية التوكين الأوفلاين مفقودة أو تالفة — جدّد التوكين"
            } else {
                when (OfflineExpiryPolicy.state(input.offlineExpiresAtMs, input.nowMs)) {
                    OfflineExpiryPolicy.State.EXPIRED ->
                        issues += "انتهت صلاحية التوكين الأوفلاين — جدّد التوكين من داخل التطبيق"
                    OfflineExpiryPolicy.State.GRACE -> {
                        val graceDays = OfflineExpiryPolicy.daysLeftInGrace(input.offlineExpiresAtMs, input.nowMs)
                        issues += "صلاحية التوكين الأوفلاين انتهت (مهلة متبقية: $graceDays يوم)"
                    }
                    OfflineExpiryPolicy.State.ACTIVE -> {
                        val remainingMs = input.offlineExpiresAtMs - input.nowMs
                        val remainingDays = remainingMs / (24L * 60L * 60L * 1000L)
                        if (remainingDays in 0L..3L) {
                            val label = if (remainingDays == 0L) "أقل من يوم" else "$remainingDays يوم"
                            issues += "تنبيه: صلاحية التوكين الأوفلاين تنتهي خلال $label"
                        }
                    }
                }
            }
        }

        input.securityAudit?.let { audit ->
            if (audit.isClockTampered) issues += "تم رصد خلل في ساعة الهاتف — فعّل الضبط التلقائي للوقت"
            if (audit.isSignatureMismatch) issues += "توقيع التطبيق غير مطابق"
            if (audit.isCloneOrVirtualDetected) issues += "التطبيق يعمل داخل بيئة وهمية/نسخة مكررة"
            if (audit.isHookFrameworkDetected) issues += "تم رصد أداة حقن على النظام"
        }

        if (!cfg.isForwardingEnabled) {
            issues += "خدمة التحويل متوقفة يدوياً من داخل التطبيق"
        }
        if (cfg.smsForwardingEnabled) {
            if (!perms.receiveSms) issues += "صلاحية استقبال SMS مفقودة"
            if (!perms.readSms) issues += "صلاحية قراءة SMS مفقودة"
            if (!cfg.smsRuleVerified) issues += "قاعدة SMS غير مختبرة — اضغط حفظ واختبار"
        }
        if (cfg.notificationForwardingEnabled) {
            if (!perms.notificationAccessGranted) {
                issues += "صلاحية الوصول للإشعارات مفقودة"
            } else if (!input.listenerConnected) {
                issues += "خدمة قراءة الإشعارات غير متصلة حالياً — أعد تشغيل الصلاحية أو الهاتف"
            }
            if (!cfg.notificationCaptureAll && cfg.effectiveNotificationPackages().isEmpty()) {
                issues += "لم يتم تحديد أي تطبيق لالتقاط إشعاراته"
            }
            if (!cfg.notificationRuleVerified) {
                issues += "قاعدة الإشعارات غير مختبرة — اضغط حفظ واختبار"
            }
        }
        if (cfg.needsSmsSendPermission && !perms.sendSms) {
            issues += "صلاحية إرسال SMS مفقودة"
        }
        if (!perms.batteryOptimizationIgnored) {
            issues += "التطبيق غير مستثنى من توفير البطارية"
        }
        if (!perms.backgroundUnrestricted) {
            issues += "التطبيق مقيّد في الخلفية"
        }
        if (!perms.backgroundDataAllowed) {
            issues += "بيانات الخلفية مقيّدة (توفير البيانات)"
        }
        if (input.droppedCount > 0) {
            issues += "توجد ${input.droppedCount} رسالة لم تُسلّم وتحتاج إعادة إرسال"
        }
        if (!cfg.isDestinationReady) {
            issues += "لا توجد وجهة إرسال مفعّلة ومكتملة"
        }
        // A destination that is on but cannot match is the silent dead end she hit: captured, held,
        // and nothing saying why.
        com.example.core.DestinationHealth.firstWarning(cfg.destinations, emptySet(), cfg)?.let {
            issues += it
        }
        val usesTelegram = cfg.enabledDestinations().any { it.kind == DestinationKind.TELEGRAM && it.isComplete }
        if (usesTelegram && !input.internetAvailable) {
            // The reading is advisory and never blocks a send: it explains, it does not decide.
            issues += "الشبكة مش ظاهرة للجهاز — الرسائل هتتحاول ولو ما وصلتش هتفضل محفوظة"
        }

        val isHealthy = issues.isEmpty()
        // Configured correctly is not the same as working. The evidence decides which sentence the
        // shop gets, so a phone that captured nothing never receives "everything is excellent".
        val evidence = input.evidence ?: EvidenceSnapshot()
        val captureProof = ProofPolicy.capture(evidence, input.nowMs)
        val deliveryProof = ProofPolicy.delivery(evidence, input.nowMs)
        val proven = ProofPolicy.endToEnd(captureProof, deliveryProof) == ProofState.PROVEN
        val signature = if (isHealthy) {
            "OK"
        } else {
            "ERR:" + issues.sorted().joinToString("|")
        }

        val header = buildString {
            when {
                !isHealthy -> append("⚠️ حالة التطبيق: توجد ملاحظات/أخطاء (${issues.size})")
                proven -> append("✅ حالة التطبيق: يعمل ومُثبت — آخر إرسال ناجح ${deliveryProof.ageLabelArabic}")
                else -> append("⚠️ حالة التطبيق: الإعدادات سليمة لكن لا يوجد دليل إرسال بعد")
            }
            if (!botLabel.isNullOrBlank()) {
                append("\n🤖 البوت: $botLabel")
            }
        }

        val details = buildString {
            append(header)
            append("\n• التحويل: ")
            append(if (cfg.isForwardingEnabled) "مفعّل" else "متوقف")
            append("\n• الرسائل بالانتظار: ${input.queuedCount}")
            append("\n• آخر إشعار تم التقاطه: ")
            append(
                if (evidence.captureQueuedAtMs > 0L) {
                    evidence.captureLabel.ifBlank { evidence.capturePackage } + " " +
                        ProofPolicy.ageArabic(input.nowMs - evidence.captureQueuedAtMs)
                } else {
                    "لم يُثبت بعد"
                }
            )
            append("\n• آخر إرسال ناجح: ")
            append(
                if (evidence.sendSuccessAtMs > 0L) {
                    evidence.sendSuccessTarget.ifBlank { evidence.sendSuccessChannel } + " " +
                        ProofPolicy.ageArabic(input.nowMs - evidence.sendSuccessAtMs)
                } else {
                    "لم يُثبت بعد"
                }
            )
            if (evidence.sendFailureAtMs > evidence.sendSuccessAtMs) {
                append("\n• آخر فشل: ")
                append(evidence.sendFailureArabic.ifBlank { evidence.sendFailureCode })
            }
            if (input.droppedCount > 0) {
                append(" • غير مسلّمة: ${input.droppedCount}")
            }
            if (input.offlineEdition) {
                append("\n• الوضع: أوفلاين")
                when {
                    input.offlineExpiresAtMs <= 0L -> append(" (الصلاحية غير معروفة)")
                    input.nowMs >= input.offlineExpiresAtMs -> {
                        val graceDays = OfflineExpiryPolicy.daysLeftInGrace(input.offlineExpiresAtMs, input.nowMs)
                        if (graceDays > 0L) append(" (مهلة $graceDays يوم)") else append(" (منتهي)")
                    }
                    else -> {
                        val days = (input.offlineExpiresAtMs - input.nowMs) / (24L * 60L * 60L * 1000L)
                        if (days == 0L) append(" (المتبقي أقل من يوم)") else append(" (المتبقي ~$days يوم)")
                    }
                }
            }
            if (issues.isNotEmpty()) {
                append("\n\nالتفاصيل:")
                issues.forEach { issue -> append("\n- $issue") }
            }
        }

        return HealthSnapshot(
            isHealthy = isHealthy,
            issues = issues,
            signature = signature,
            reportArabic = details,
            proven = proven
        )
    }

    fun shouldSendAlert(
        previousSignature: String,
        currentSignature: String,
        lastSentAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (currentSignature.isBlank()) return false
        if (previousSignature.isBlank()) {
            // Do not spam an "OK" message on fresh boot; alert immediately if already broken.
            return currentSignature != "OK"
        }
        if (previousSignature != currentSignature) return true
        if (currentSignature != "OK" && (nowMs - lastSentAtMs) >= ERROR_REMINDER_INTERVAL_MS) return true
        return false
    }

    fun buildDisconnectMessage(botLabel: String): String =
        "⚠️ تم فصل/إيقاف هذا البوت ($botLabel) في تطبيق حصن الرسائل.\n" +
            "لن تصلك رسائل جديدة حتى تتم إعادة تفعيله من داخل التطبيق."

    fun buildReconnectMessage(botLabel: String): String =
        "✅ تمت إعادة تفعيل هذا البوت ($botLabel) في تطبيق حصن الرسائل.\n" +
            "البوت متصل وجاهز لاستقبال الرسائل."

    fun buildServiceStateMessage(enabled: Boolean): String = if (enabled) {
        "▶️ تم تشغيل خدمة التحويل في حصن الرسائل — التطبيق يعمل الآن."
    } else {
        "⏸ تم إيقاف خدمة التحويل مؤقتاً من داخل التطبيق.\nلن تُحوّل رسائل جديدة حتى إعادة التشغيل."
    }

    suspend fun buildLiveSnapshot(context: Context): HealthSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val repo = app.securityRepository
        val dao = app.database.smsDispatchDao()
        val edition = OfflineEditionStore(app.vault)
        val config = repo.getForwardingConfig()
        val license = runCatching { repo.evaluateActiveLicense() }.getOrNull()
        val audit = runCatching { repo.runSecurityAudit() }.getOrNull()
        val perms = PermissionsHelper.getSnapshot(app)
        val queued = runCatching { dao.countQueued() }.getOrDefault(0)
        val dropped = runCatching { dao.countDropped() }.getOrDefault(0)
        buildSnapshot(
            HealthInput(
                config = config,
                permissions = perms,
                listenerConnected = NotificationRelayService.isListenerConnected.value,
                queuedCount = queued,
                droppedCount = dropped,
                securityAudit = audit,
                licenseActive = license is LicenseSessionState.ActiveUser,
                offlineEdition = edition.isOfflineEdition(),
                offlineExpiresAtMs = edition.expiresAtMs(),
                nowMs = System.currentTimeMillis(),
                internetAvailable = com.example.core.NetworkTruth.read(app).connected,
                evidence = EvidenceLedger.snapshot(app)
            )
        )
    }

    suspend fun buildLiveReport(context: Context): String = buildLiveSnapshot(context).reportArabic

    suspend fun notifyDestination(
        destination: DispatchDestination,
        text: String,
        transport: TelegramBotTransport = TelegramBotHttpTransport()
    ): Boolean {
        if (destination.kind != DestinationKind.TELEGRAM || !destination.isComplete) return false
        return runCatching {
            transport.sendMessage(destination.botToken, destination.chatId, text, withKeyboard = false)
        }.getOrDefault(false)
    }

    suspend fun notifyAllEnabledBots(
        context: Context,
        text: String,
        transport: TelegramBotTransport = TelegramBotHttpTransport()
    ): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val bots = app.securityRepository.destinationStore.load()
            .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        var sent = 0
        for (bot in bots) {
            if (notifyDestination(bot, text, transport)) sent++
        }
        sent
    }

    /**
     * Sends [text] ONCE per Telegram chatId pool using circular round-robin and failover across
     * enabled bots in that pool, so automatic alerts never spam every bot in the same card.
     */
    suspend fun notifyPoolsOnce(
        context: Context,
        text: String,
        transport: TelegramBotTransport = TelegramBotHttpTransport()
    ): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val bots = app.securityRepository.destinationStore.load()
            .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        if (bots.isEmpty()) return@withContext 0
        val pools = bots.groupBy { it.chatId.trim().ifBlank { it.id } }
        val nowMs = System.currentTimeMillis()
        var deliveredPools = 0
        for ((chatKey, poolBots) in pools) {
            val ordered = BotPoolCoordinator.shared.orderedCandidates(poolBots, chatKey, nowMs)
            for (bot in ordered) {
                if (notifyDestination(bot, text, transport)) {
                    BotPoolCoordinator.shared.recordSuccess(bot.id, nowMs)
                    deliveredPools++
                    break
                }
            }
        }
        deliveredPools
    }

    /**
     * Sends an immediate status alert through the first healthy enabled Telegram bot, preferring
     * bots other than [excludeBotToken] so a dead/blocked bot cannot hide its own failure alert.
     */
    suspend fun sendImmediateBotAlert(
        context: Context,
        text: String,
        excludeBotToken: String? = null,
        preferredChatId: String? = null,
        transport: TelegramBotTransport = TelegramBotHttpTransport()
    ): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val bots = app.securityRepository.destinationStore.load()
            .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        if (bots.isEmpty()) return@withContext false
        val safeText = BotPoolCoordinator.sanitizeForUser(text)
        val cleanPreferred = preferredChatId?.trim().orEmpty()
        val ordered = bots.sortedWith(
            compareBy<DispatchDestination> {
                if (cleanPreferred.isNotEmpty() && it.chatId.trim() == cleanPreferred) 0 else 1
            }
                .thenBy { if (!excludeBotToken.isNullOrBlank() && it.botToken == excludeBotToken) 1 else 0 }
                .thenBy { if (BotPoolCoordinator.shared.isAvailable(it.id, System.currentTimeMillis())) 0 else 1 }
        )
        for (bot in ordered) {
            if (notifyDestination(bot, safeText, transport)) return@withContext true
        }
        false
    }

    suspend fun notifyIfHealthChanged(
        context: Context,
        transport: TelegramBotTransport = TelegramBotHttpTransport()
    ): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val bots = app.securityRepository.destinationStore.load()
            .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        if (bots.isEmpty()) return@withContext false

        val snapshot = buildLiveSnapshot(app)
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previousSig = prefs.getString(KEY_LAST_SIGNATURE, "").orEmpty()
        val lastSentAt = prefs.getLong(KEY_LAST_SENT_AT, 0L)
        val now = System.currentTimeMillis()

        if (!shouldSendAlert(previousSig, snapshot.signature, lastSentAt, now)) {
            return@withContext false
        }

        val prefix = when {
            snapshot.isHealthy && snapshot.proven && previousSig.startsWith("ERR:") ->
                "✅ تم حل المشكلة وعاد التطبيق للعمل طبيعياً:\n\n"
            snapshot.isHealthy && previousSig.startsWith("ERR:") ->
                "✅ تم حل المشكلة المسجلة. شغّل الاختبار الشامل للتأكد أن الرسائل تصل:\n\n"
            else -> ""
        }
        val text = prefix + snapshot.reportArabic
        val sentAny = notifyPoolsOnce(app, text, transport) > 0
        if (sentAny) {
            prefs.edit()
                .putString(KEY_LAST_SIGNATURE, snapshot.signature)
                .putLong(KEY_LAST_SENT_AT, now)
                .apply()
        }
        sentAny
    }
}
