package com.example.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.HisnApplication
import com.example.R
import com.example.data.DispatchStatus
import com.example.data.LicenseSessionState
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SmsDispatcher(private val context: Context) {

    private val app = context.applicationContext as HisnApplication
    private val securityRepo = app.securityRepository
    private val dispatchDao: SmsDispatchDao = app.database.smsDispatchDao()

    suspend fun drainQueue(): Int {
        return dispatchMutex.withLock {
            val license = securityRepo.evaluateActiveLicense()
            val audit = securityRepo.runSecurityAudit()
            val config = securityRepo.getForwardingConfig()

            val now = System.currentTimeMillis()
            val batch = dispatchDao.getActionableBatch(now)
            if (batch.isEmpty()) return@withLock 0

            if (license !is LicenseSessionState.ActiveUser || audit.hasCriticalThreat) {
                val reason = when {
                    license is LicenseSessionState.ClockTampered -> "موقوف: تم رصد تلاعب بساعة النظام"
                    audit.hasCriticalThreat -> "موقوف: تهديد أمني على بيئة التطبيق"
                    else -> "موقوف: الترخيص منتهي أو غير مفعل"
                }
                batch.forEach { entity ->
                    dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                }
                return@withLock 0
            }

            if (!PermissionsHelper.getSnapshot(context).sendSms) {
                batch.forEach { entity ->
                    val reason = "صلاحية إرسال SMS غير ممنوحة"
                    if (entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST) {
                        dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                    } else {
                        scheduleRetryOrFail(dispatchDao, entity, reason)
                    }
                    SmsFailureNotifier.reportFailure(
                        context = context,
                        dispatchId = entity.id,
                        targetPhone = entity.targetPhone,
                        errorCode = -1,
                        reasonArabic = reason,
                        isSimTest = entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
                    )
                }
                return@withLock 0
            }

            var processed = 0
            for (item in batch) {
                val ok = dispatchSingleInternal(item, config.preferredSubscriptionId, config.includeSenderHeader)
                if (ok) {
                    processed++
                    if (batch.size > 1) delay(1500L)
                }
            }
            processed
        }
    }

    suspend fun sendSingleDispatchNow(dispatchId: Long): Boolean {
        return dispatchMutex.withLock {
            val entity = dispatchDao.getById(dispatchId) ?: return@withLock false
            val isSimTest = entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
            val config = securityRepo.getForwardingConfig()

            if (!PermissionsHelper.getSnapshot(context).sendSms) {
                val reason = "صلاحية إرسال SMS غير ممنوحة على هذا الهاتف"
                dispatchDao.updateStatus(entity.id, DispatchStatus.FAILED, reason, System.currentTimeMillis())
                SmsFailureNotifier.reportFailure(
                    context = context,
                    dispatchId = entity.id,
                    targetPhone = entity.targetPhone,
                    errorCode = -1,
                    reasonArabic = reason,
                    isSimTest = isSimTest
                )
                return@withLock false
            }

            dispatchSingleInternal(entity, config.preferredSubscriptionId, config.includeSenderHeader)
        }
    }

    private suspend fun dispatchSingleInternal(
        item: SmsDispatchEntity,
        defaultSubId: Int,
        includeSenderHeader: Boolean
    ): Boolean {
        val isSimTest = item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
        if (item.targetPhone.count { it.isDigit() } !in 8..16) {
            val err = "رقم الهاتف المستهدف غير صالح للإرسال"
            dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, err, System.currentTimeMillis())
            SmsFailureNotifier.reportFailure(
                context = context,
                dispatchId = item.id,
                targetPhone = item.targetPhone,
                errorCode = -3,
                reasonArabic = err,
                isSimTest = isSimTest
            )
            return false
        }

        val subId = if (item.subscriptionId > 0) item.subscriptionId else defaultSubId
        val smsManager = SimSlotHelper.resolveSmsManager(context, subId)

        val bodyToSend = when {
            isSimTest -> item.messageBody
            includeSenderHeader -> {
                val sectionLabel = item.matchedSection.ifBlank { "SMS" }
                context.getString(
                    R.string.forwarded_prefix_section,
                    sectionLabel,
                    item.originalSender.ifBlank { "غير معروف" },
                    item.messageBody
                )
            }
            else -> item.messageBody
        }

        dispatchDao.updateStatus(item.id, DispatchStatus.SENDING, null, System.currentTimeMillis())

        val sendResult = runCatching {
            val parts = smsManager.divideMessage(bodyToSend)
            val partCount = parts.size.coerceAtLeast(1)
            val sentIntents = ArrayList<PendingIntent>(partCount)
            val deliveredIntents = ArrayList<PendingIntent>(partCount)
            val reqBase = ((item.id % 50_000L).toInt() * 400)

            for (i in 0 until partCount) {
                val isLastPart = i == partCount - 1
                val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_SENT
                    putExtra(SmsStatusReceiver.EXTRA_DISPATCH_ID, item.id)
                    putExtra(SmsStatusReceiver.EXTRA_IS_LAST_PART, isLastPart)
                    putExtra(SmsStatusReceiver.EXTRA_IS_SIM_TEST, isSimTest)
                }
                val deliveredIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                    putExtra(SmsStatusReceiver.EXTRA_DISPATCH_ID, item.id)
                    putExtra(SmsStatusReceiver.EXTRA_IS_LAST_PART, isLastPart)
                    putExtra(SmsStatusReceiver.EXTRA_IS_SIM_TEST, isSimTest)
                }
                val partOffset = (i.coerceAtMost(199) * 2)
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + partOffset,
                        sentIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
                deliveredIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + partOffset + 1,
                        deliveredIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }

            smsManager.sendMultipartTextMessage(
                item.targetPhone,
                null,
                parts,
                sentIntents,
                deliveredIntents
            )
        }

        if (sendResult.isFailure) {
            val err = sendResult.exceptionOrNull()?.localizedMessage
                ?: "تعذر إرسال الرسالة: تحقق من الرصيد وصلاحية الشريحة"
            if (isSimTest) {
                dispatchDao.updateStatus(item.id, DispatchStatus.FAILED, err, System.currentTimeMillis())
            } else {
                scheduleRetryOrFail(dispatchDao, item, err)
            }
            SmsFailureNotifier.reportFailure(
                context = context,
                dispatchId = item.id,
                targetPhone = item.targetPhone,
                errorCode = -2,
                reasonArabic = err,
                isSimTest = isSimTest
            )
            return false
        }
        return true
    }

    companion object {
        private val dispatchMutex = Mutex()
        private val RETRY_DELAYS_MS = longArrayOf(30_000L, 120_000L, 300_000L, 600_000L)

        suspend fun scheduleRetryOrFail(
            dao: SmsDispatchDao,
            entity: SmsDispatchEntity,
            reason: String
        ) {
            val now = System.currentTimeMillis()
            val nextAttempt = entity.retryCount + 1
            if (nextAttempt > RETRY_DELAYS_MS.size) {
                dao.updateStatus(entity.id, DispatchStatus.FAILED, reason, now)
            } else {
                val delayMs = RETRY_DELAYS_MS[nextAttempt - 1]
                dao.scheduleRetry(
                    id = entity.id,
                    status = DispatchStatus.RETRY_SCHEDULED,
                    retryCount = nextAttempt,
                    nextRetryAtMs = now + delayMs,
                    errorReason = reason,
                    nowMs = now
                )
            }
        }
    }
}
