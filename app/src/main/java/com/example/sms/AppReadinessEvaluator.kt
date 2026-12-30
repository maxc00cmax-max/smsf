package com.example.sms

import com.example.data.DestinationKind
import com.example.data.ForwardingConfig
import com.example.security.OfflineExpiryPolicy
import com.example.security.SecurityAuditReport

enum class ReadinessSeverity {
    CRITICAL,
    WARNING
}

enum class ReadinessFixTarget {
    ENABLE_FORWARDING,
    SMS_SOURCE_PAGE,
    NOTIFICATION_TARGET_PAGE,
    DESTINATIONS_PAGE,
    PERMISSIONS_PAGE,
    GRANT_SMS_PERMISSIONS,
    GRANT_SEND_SMS,
    GRANT_PHONE_STATE,
    OPEN_NOTIFICATION_ACCESS,
    REBIND_LISTENER,
    OPEN_APP_INFO,
    OPEN_BATTERY_EXEMPT,
    OPEN_BACKGROUND_DATA,
    OPEN_AUTO_REVOKE,
    OPEN_OEM_AUTOSTART,
    OPEN_DATE_SETTINGS,
    RETRY_DROPPED,
    RUN_SELF_TEST,
    NONE
}

data class ReadinessIssue(
    val id: String,
    val titleArabic: String,
    val detailArabic: String,
    val severity: ReadinessSeverity,
    val fixLabelArabic: String,
    val fixTarget: ReadinessFixTarget
)

data class AppReadinessInput(
    val config: ForwardingConfig,
    val permissions: PermissionsSnapshot,
    val listenerConnected: Boolean,
    val serviceRunning: Boolean,
    val internetAvailable: Boolean,
    val licenseActive: Boolean,
    val offlineEdition: Boolean,
    val offlineExpiresAtMs: Long,
    val securityAudit: SecurityAuditReport?,
    val queuedCount: Int,
    val droppedCount: Int,
    val lastDispatchError: String?,
    val nowMs: Long,
    /**
     * What actually happened, as opposed to what is configured. An empty snapshot means nothing has
     * been proven yet, which the report must never call ready.
     */
    val evidence: EvidenceSnapshot = EvidenceSnapshot()
)

data class AppReadinessReport(
    val readinessPercent: Int,
    val isReadyEndToEnd: Boolean,
    val hasCriticalBlocker: Boolean,
    val issues: List<ReadinessIssue>,
    val summaryArabic: String,
    /** True only when capture and delivery both produced recent evidence. */
    val isProvenEndToEnd: Boolean = false,
    val captureProof: ProofVerdict = ProofVerdict(ProofState.UNKNOWN, "", ""),
    val deliveryProof: ProofVerdict = ProofVerdict(ProofState.UNKNOWN, "", ""),
    val queueProof: ProofVerdict = ProofVerdict(ProofState.UNKNOWN, "", "")
) {
    val criticalCount: Int get() = issues.count { it.severity == ReadinessSeverity.CRITICAL }
    val warningCount: Int get() = issues.count { it.severity == ReadinessSeverity.WARNING }
}

/**
 * Single end-to-end readiness evaluator that answers why messages are or are not arriving,
 * including lock-screen survival, listener binding, verified rules, bots, internet, and license.
 */
object AppReadinessEvaluator {

    fun evaluate(input: AppReadinessInput): AppReadinessReport {
        val issues = mutableListOf<ReadinessIssue>()
        val cfg = input.config
        val perms = input.permissions
        val usesTelegram = cfg.enabledDestinations().any { it.kind == DestinationKind.TELEGRAM && it.isComplete }

        var totalChecks = 0
        var passedChecks = 0
        fun check(ok: Boolean, onFail: () -> ReadinessIssue) {
            totalChecks++
            if (ok) {
                passedChecks++
            } else {
                issues += onFail()
            }
        }

        // 1. License & offline expiry
        val licenseOk = input.licenseActive && !(
            input.offlineEdition &&
                input.offlineExpiresAtMs > 0L &&
                OfflineExpiryPolicy.state(input.offlineExpiresAtMs, input.nowMs) == OfflineExpiryPolicy.State.EXPIRED
            )
        check(licenseOk) {
            ReadinessIssue(
                id = "license_inactive",
                titleArabic = "الترخيص غير نشط أو منتهٍ",
                detailArabic = if (input.offlineEdition) {
                    "صلاحية توكين النسخة الأوفلاين انتهت — جدّد التوكين لاستئناف التحويل."
                } else {
                    "التطبيق متوقف لأن الترخيص غير مفعّل."
                },
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "تحديث",
                fixTarget = ReadinessFixTarget.NONE
            )
        }

        // 2. Clock tamper / integrity threats
        val audit = input.securityAudit
        check(audit?.isClockTampered != true) {
            ReadinessIssue(
                id = "clock_tampered",
                titleArabic = "خلل في ساعة الهاتف",
                detailArabic = "فعّل الضبط التلقائي للتاريخ والوقت حتى يعمل التطبيق دون توقف.",
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "ضبط الوقت",
                fixTarget = ReadinessFixTarget.OPEN_DATE_SETTINGS
            )
        }
        val nonClockThreat = audit != null && (
            audit.isDebuggerDetected ||
                audit.isHookFrameworkDetected ||
                audit.isSignatureMismatch ||
                audit.isCloneOrVirtualDetected
            )
        check(!nonClockThreat) {
            ReadinessIssue(
                id = "security_threat",
                titleArabic = "حظر أمني يمنع التحويل",
                detailArabic = "تم رصد تعديل أو بيئة غير موثوقة تمنع عمل التطبيق.",
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "تحديث",
                fixTarget = ReadinessFixTarget.NONE
            )
        }

        // 3. Master switch & source selection
        check(cfg.isForwardingEnabled) {
            ReadinessIssue(
                id = "forwarding_off",
                titleArabic = "خدمة التحويل متوقفة",
                detailArabic = "مفتاح التشغيل الرئيسي في التطبيق مغلق الآن ولن يُحوّل أي شيء.",
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "تشغيل الآن",
                fixTarget = ReadinessFixTarget.ENABLE_FORWARDING
            )
        }
        check(cfg.smsForwardingEnabled || cfg.notificationForwardingEnabled) {
            ReadinessIssue(
                id = "no_source",
                titleArabic = "لم يتم تفعيل أي مصدر للالتقاط",
                detailArabic = "فعّل رسائل SMS أو إشعارات التطبيقات من الإعدادات.",
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "اختيار مصدر",
                fixTarget = ReadinessFixTarget.SMS_SOURCE_PAGE
            )
        }

        // 4. SMS source permissions & verified rule
        if (cfg.smsForwardingEnabled) {
            check(perms.receiveSms && perms.readSms) {
                ReadinessIssue(
                    id = "sms_perms_missing",
                    titleArabic = "صلاحية قراءة أو استقبال SMS مفقودة",
                    detailArabic = "لن يلتقط التطبيق الرسائل الواردة أو الفائتة بدون إذن SMS.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "منح الإذن",
                    fixTarget = ReadinessFixTarget.GRANT_SMS_PERMISSIONS
                )
            }
            val smsTargetConfigured = cfg.matchMode == com.example.data.SectionMatchMode.ALL_SMS ||
                cfg.sectionName.isNotBlank() ||
                cfg.hasBotSmsScope
            check(smsTargetConfigured) {
                ReadinessIssue(
                    id = "sms_section_empty",
                    titleArabic = "لم يتم تحديد صندوق أو مرسل SMS",
                    detailArabic = "حدد اسم المرسل أو اختر كل رسائل SMS من الإعدادات.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "إعداد SMS",
                    fixTarget = ReadinessFixTarget.SMS_SOURCE_PAGE
                )
            }
            check(cfg.smsRuleVerified) {
                ReadinessIssue(
                    id = "sms_rule_unverified",
                    titleArabic = "قاعدة SMS غير مختبرة",
                    detailArabic = "افتح إعداد SMS واضغط حفظ واختبار حتى يبدأ الالتقاط.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "اختبار SMS",
                    fixTarget = ReadinessFixTarget.SMS_SOURCE_PAGE
                )
            }
        }

        // 5. Notification source permission, live binding, selected apps, and verified rule
        if (cfg.notificationForwardingEnabled) {
            check(perms.notificationAccessGranted) {
                ReadinessIssue(
                    id = "notif_access_missing",
                    titleArabic = "إذن قراءة الإشعارات غير مفعّل",
                    detailArabic = "فعّل «game» من الوصول للإشعارات (وفي أندرويد 13+ اسمح بالإعدادات المقيدة من معلومات التطبيق ⋮).",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "تفعيل الإذن",
                    fixTarget = ReadinessFixTarget.OPEN_NOTIFICATION_ACCESS
                )
            }
            if (perms.notificationAccessGranted) {
                check(input.listenerConnected) {
                    ReadinessIssue(
                        id = "notif_listener_disconnected",
                        titleArabic = "خدمة الإشعارات غير متصلة فعلياً",
                        detailArabic = "التطبيق يعيد ربطها تلقائياً عند كل دورة — إن استمرت مفصولة فتأكد من عدم تقييد البطارية أو الإيقاف الإجباري.",
                        severity = ReadinessSeverity.CRITICAL,
                        fixLabelArabic = "إعادة ربط",
                        fixTarget = ReadinessFixTarget.REBIND_LISTENER
                    )
                }
            }
            check(cfg.notificationCaptureAll || cfg.effectiveNotificationPackages().isNotEmpty()) {
                ReadinessIssue(
                    id = "notif_apps_empty",
                    titleArabic = "لم يتم اختيار تطبيق للإشعارات",
                    detailArabic = "حدد التطبيق المطلوب التقاط إشعاراته أو فعّل كل التطبيقات.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "اختيار تطبيق",
                    fixTarget = ReadinessFixTarget.NOTIFICATION_TARGET_PAGE
                )
            }
            check(cfg.notificationRuleVerified) {
                ReadinessIssue(
                    id = "notif_rule_unverified",
                    titleArabic = "قاعدة الإشعارات غير مختبرة",
                    detailArabic = "افتح إعداد الإشعارات واضغط حفظ واختبار لتفعيل الرصد.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "اختبار القاعدة",
                    fixTarget = ReadinessFixTarget.NOTIFICATION_TARGET_PAGE
                )
            }
        }

        // 6. Destinations & SMS sending permissions
        check(cfg.isDestinationReady) {
            ReadinessIssue(
                id = "destination_not_ready",
                titleArabic = "لا توجد وجهة إرسال جاهزة",
                detailArabic = "فعّل بوت تليجرام واحد على الأقل (واضغط Start له) أو تحقق من رقم SMS.",
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "إعداد الوجهة",
                fixTarget = ReadinessFixTarget.DESTINATIONS_PAGE
            )
        }
        if (cfg.needsSmsSendPermission) {
            check(perms.sendSms) {
                ReadinessIssue(
                    id = "send_sms_missing",
                    titleArabic = "صلاحية إرسال SMS مفقودة",
                    detailArabic = "مطلوبة لأن لديك وجهة إرسال عبر SMS.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "منح الإذن",
                    fixTarget = ReadinessFixTarget.GRANT_SEND_SMS
                )
            }
            check(perms.readPhoneState) {
                ReadinessIssue(
                    id = "phone_state_missing",
                    titleArabic = "صلاحية قراءة الشريحة مفقودة",
                    detailArabic = "تساعد على الإرسال من الشريحة الصحيحة عند وجود شريحتين.",
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "منح الإذن",
                    fixTarget = ReadinessFixTarget.GRANT_PHONE_STATE
                )
            }
        }

        // 7. Internet for Telegram
        if (usesTelegram) {
            check(input.internetAvailable) {
                ReadinessIssue(
                    id = "no_internet",
                    titleArabic = "لا يوجد اتصال بالإنترنت حالياً",
                    detailArabic = "الرسائل تُحفظ في الطابور وتُرسل تلقائياً فور عودة الإنترنت.",
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "تحديث",
                    fixTarget = ReadinessFixTarget.NONE
                )
            }
        }

        // 8. Lock-screen & 24/7 anti-sleep survival
        check(perms.batteryOptimizationIgnored) {
            ReadinessIssue(
                id = "battery_optimized",
                titleArabic = "توفير البطارية قد يوقف التطبيق عند القفل",
                detailArabic = "استثنِ التطبيق من تحسين البطارية لضمان العمل أثناء قفل الشاشة.",
                severity = ReadinessSeverity.WARNING,
                fixLabelArabic = "إلغاء التقييد",
                fixTarget = ReadinessFixTarget.OPEN_BATTERY_EXEMPT
            )
        }
        check(perms.backgroundUnrestricted) {
            ReadinessIssue(
                id = "background_restricted",
                titleArabic = "التشغيل بالخلفية مقيّد",
                detailArabic = "اختر «غير مقيد» في بطارية التطبيق من معلومات التطبيق.",
                severity = ReadinessSeverity.WARNING,
                fixLabelArabic = "فتح الإعدادات",
                fixTarget = ReadinessFixTarget.OPEN_APP_INFO
            )
        }
        if (usesTelegram) {
            check(perms.backgroundDataAllowed) {
                ReadinessIssue(
                    id = "background_data_blocked",
                    titleArabic = "بيانات الخلفية مقطوعة (توفير البيانات)",
                    detailArabic = "اسمح للتطبيق باستخدام البيانات في الخلفية ليرسل للبوت والشاشة مغلقة.",
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "السماح",
                    fixTarget = ReadinessFixTarget.OPEN_BACKGROUND_DATA
                )
            }
        }
        check(perms.autoRevokeWhitelisted) {
            ReadinessIssue(
                id = "auto_revoke_enabled",
                titleArabic = "النظام قد يسحب الصلاحيات عند عدم فتح التطبيق",
                detailArabic = "أوقف خيار «إزالة الأذونات تلقائياً» ليظل يعمل طوال الوقت.",
                severity = ReadinessSeverity.WARNING,
                fixLabelArabic = "إيقاف السحب",
                fixTarget = ReadinessFixTarget.OPEN_AUTO_REVOKE
            )
        }

        // 9. Running foreground service & dropped queue diagnostics
        if (cfg.isForwardingEnabled && cfg.isReadyToForward && licenseOk && audit?.hasCriticalThreat != true) {
            check(input.serviceRunning) {
                ReadinessIssue(
                    id = "service_stopped",
                    titleArabic = "خدمة الخلفية متوقفة حالياً",
                    detailArabic = "اضغط «فحص وإعادة ربط الآن» لإعادة تشغيل الخدمة فوراً.",
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "إعادة تشغيل",
                    fixTarget = ReadinessFixTarget.REBIND_LISTENER
                )
            }
        }
        if (input.droppedCount > 0) {
            issues += ReadinessIssue(
                id = "dropped_messages",
                titleArabic = "توجد ${input.droppedCount} رسالة لم تُسلّم",
                detailArabic = input.lastDispatchError?.takeIf { it.isNotBlank() }
                    ?: "اضغط إعادة الإرسال بعد معالجة السبب.",
                severity = ReadinessSeverity.WARNING,
                fixLabelArabic = "إعادة الإرسال",
                fixTarget = ReadinessFixTarget.RETRY_DROPPED
            )
        }

        // Non-blocking expiry reminders
        if (input.offlineEdition && licenseOk && input.offlineExpiresAtMs > 0L) {
            when (OfflineExpiryPolicy.state(input.offlineExpiresAtMs, input.nowMs)) {
                OfflineExpiryPolicy.State.GRACE -> {
                    val days = OfflineExpiryPolicy.daysLeftInGrace(input.offlineExpiresAtMs, input.nowMs)
                    issues += ReadinessIssue(
                        id = "offline_grace",
                        titleArabic = "انتهى التوكين (مهلة $days يوم)",
                        detailArabic = "جدّد توكين النسخة الأوفلاين قبل التوقف الكامل.",
                        severity = ReadinessSeverity.WARNING,
                        fixLabelArabic = "تحديث",
                        fixTarget = ReadinessFixTarget.NONE
                    )
                }
                OfflineExpiryPolicy.State.ACTIVE -> {
                    val days = (input.offlineExpiresAtMs - input.nowMs) / (24L * 60L * 60L * 1000L)
                    if (days in 0L..3L) {
                        issues += ReadinessIssue(
                            id = "offline_expiring",
                            titleArabic = "قرب انتهاء التوكين",
                            detailArabic = if (days == 0L) "المتبقي أقل من يوم." else "المتبقي $days يوم تقريباً.",
                            severity = ReadinessSeverity.WARNING,
                            fixLabelArabic = "تحديث",
                            fixTarget = ReadinessFixTarget.NONE
                        )
                    }
                }
                OfflineExpiryPolicy.State.EXPIRED -> Unit
            }
        }

        // 10. Evidence: did the pipeline ever actually run?
        //
        // Everything above is a statement about configuration. A phone can satisfy every one of them
        // and still have captured nothing and delivered nothing, which is exactly how the app used
        // to show a green card on a phone that was silently doing nothing. These checks are the
        // answer to "is it working", and they can only pass on a timestamp written by the pipeline.
        val captureSource = cfg.notificationForwardingEnabled || cfg.smsForwardingEnabled
        val captureProof = ProofPolicy.capture(input.evidence, input.nowMs)
        val deliveryProof = ProofPolicy.delivery(input.evidence, input.nowMs)
        val queueProof = ProofPolicy.queue(input.evidence, input.queuedCount, input.nowMs)
        val usesTelegramForProof = usesTelegram
        if (captureSource && cfg.isForwardingEnabled && licenseOk) {
            if (captureProof.state == ProofState.STALE) {
                issues += ReadinessIssue(
                    id = "capture_stale",
                    titleArabic = "لا يوجد دليل حديث أن الالتقاط يعمل",
                    detailArabic = captureProof.detailArabic,
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "اختبار الآن",
                    fixTarget = ReadinessFixTarget.RUN_SELF_TEST
                )
            } else if (!captureProof.proven) {
                issues += ReadinessIssue(
                    id = "capture_unproven",
                    titleArabic = "الالتقاط لم يُثبت بعد",
                    detailArabic = captureProof.detailArabic,
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "اختبار الآن",
                    fixTarget = ReadinessFixTarget.RUN_SELF_TEST
                )
            }
        }
        if (usesTelegramForProof && cfg.isForwardingEnabled && licenseOk) {
            when (deliveryProof.state) {
                ProofState.FAILED -> issues += ReadinessIssue(
                    id = "delivery_failed",
                    titleArabic = "آخر إرسال إلى تليجرام فشل",
                    detailArabic = deliveryProof.detailArabic,
                    severity = ReadinessSeverity.CRITICAL,
                    fixLabelArabic = "اختبار وإصلاح",
                    fixTarget = ReadinessFixTarget.RUN_SELF_TEST
                )
                ProofState.STALE -> issues += ReadinessIssue(
                    id = "delivery_stale",
                    titleArabic = "لا يوجد دليل حديث أن الإرسال يعمل",
                    detailArabic = deliveryProof.detailArabic,
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "اختبار الآن",
                    fixTarget = ReadinessFixTarget.RUN_SELF_TEST
                )
                ProofState.UNKNOWN -> issues += ReadinessIssue(
                    id = "delivery_unproven",
                    titleArabic = "لم يصل شيء إلى تليجرام بعد",
                    detailArabic = deliveryProof.detailArabic,
                    severity = ReadinessSeverity.WARNING,
                    fixLabelArabic = "اختبار الآن",
                    fixTarget = ReadinessFixTarget.RUN_SELF_TEST
                )
                ProofState.PROVEN -> Unit
            }
        }
        if (queueProof.state == ProofState.FAILED) {
            issues += ReadinessIssue(
                id = "queue_stuck",
                titleArabic = "الطابور لا يتقدم",
                detailArabic = queueProof.detailArabic,
                severity = ReadinessSeverity.CRITICAL,
                fixLabelArabic = "إصلاح",
                fixTarget = ReadinessFixTarget.RUN_SELF_TEST
            )
        }

        val hasCritical = issues.any { it.severity == ReadinessSeverity.CRITICAL }
        val proven = ProofPolicy.endToEnd(captureProof, deliveryProof) == ProofState.PROVEN
        val rawPercent = if (totalChecks == 0) 100 else (passedChecks * 100) / totalChecks
        // A configuration can be perfect and still unproven. 100% is reserved for a pipeline that
        // showed evidence, so the number cannot promise more than the app knows.
        val readinessPercent = when {
            hasCritical && rawPercent >= 100 -> 95
            !proven -> minOf(rawPercent, 90)
            else -> rawPercent
        }
        val sortedIssues = issues.sortedBy { if (it.severity == ReadinessSeverity.CRITICAL) 0 else 1 }
        val summary = when {
            hasCritical -> "متوقف أو محجوب: ${sortedIssues.first().titleArabic}"
            // Unproven comes before "working with warnings": a phone that captured nothing has not
            // earned the word working, however tidy its settings are.
            !proven -> buildString {
                append("لا يوجد دليل أن الرسائل تصل بعد — شغّل الاختبار الشامل")
                if (sortedIssues.isNotEmpty()) append(" (${sortedIssues.size} تنبيه)")
            }
            sortedIssues.isNotEmpty() -> "يعمل ومُثبت مع ${sortedIssues.size} تنبيه لتحسين الاستقرار"
            else -> "جاهز ومُثبت — آخر إرسال ناجح ${deliveryProof.ageLabelArabic.ifBlank { "مؤخراً" }}"
        }
        return AppReadinessReport(
            readinessPercent = readinessPercent,
            isReadyEndToEnd = !hasCritical && sortedIssues.isEmpty() && proven,
            hasCriticalBlocker = hasCritical,
            issues = sortedIssues,
            summaryArabic = summary,
            isProvenEndToEnd = proven,
            captureProof = captureProof,
            deliveryProof = deliveryProof,
            queueProof = queueProof
        )
    }
}
