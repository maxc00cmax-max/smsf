package com.example.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.example.HisnApplication
import com.example.data.DispatchStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val dispatchId = intent.getLongExtra(EXTRA_DISPATCH_ID, -1L)
        val isLastPart = intent.getBooleanExtra(EXTRA_IS_LAST_PART, true)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 0)
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, -1)
        val isSimTestExtra = intent.getBooleanExtra(EXTRA_IS_SIM_TEST, false)
        if (dispatchId <= 0L) return

        val pendingResult = goAsync()
        val resultCode = resultCode
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? HisnApplication ?: return@launch
                val dao = app.database.smsDispatchDao()
                val now = System.currentTimeMillis()
                val entity = dao.getById(dispatchId) ?: return@launch
                if (attempt != entity.retryCount || partCount <= 0) return@launch
                val isSimTest = isSimTestExtra || entity.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST

                when (intent.action) {
                    ACTION_SMS_SENT -> {
                        if (resultCode == Activity.RESULT_OK) {
                            if (isLastPart) {
                                if (entity.status == DispatchStatus.SENDING && partCount == 1) {
                                    dao.updateStatus(dispatchId, DispatchStatus.SENT, null, now)
                                }
                                if (isSimTest && partCount == 1) {
                                    SmsFailureNotifier.updateSimTestState(
                                        SimTestOutcome(
                                            state = SimTestState.SENT_OK,
                                            dispatchId = dispatchId,
                                            targetPhone = entity.targetPhone,
                                            messageArabic = "نجح الإرسال! قبلت شبكة الاتصالات الرسالة، مما يؤكد وجود رصيد وصلاحية للشريحة.",
                                            errorCode = 0,
                                            timestampMs = now
                                        )
                                    )
                                    SmsFailureNotifier.dismissAlert(context)
                                }
                            }
                        } else {
                            val reason = SmsFailureNotifier.mapCarrierErrorArabic(resultCode)
                            val targetPhone = entity.targetPhone
                            if (entity.status !in listOf(DispatchStatus.SENDING, DispatchStatus.SENT_UNCONFIRMED)) return@launch
                            val canRetry = partCount == 1 && isTransientCarrierError(resultCode) &&
                                entity.status == DispatchStatus.SENDING
                            val terminal = if (!isSimTest && canRetry) {
                                SmsDispatcher.scheduleRetryOrFail(dao, entity, reason)
                            } else {
                                val status = if (partCount > 1) DispatchStatus.SENT_UNCONFIRMED else DispatchStatus.FAILED
                                dao.updateStatus(dispatchId, status, reason, now)
                                true
                            }
                            if (terminal) {
                                SmsFailureNotifier.reportFailure(
                                    context = context,
                                    dispatchId = dispatchId,
                                    targetPhone = targetPhone,
                                    errorCode = resultCode,
                                    reasonArabic = reason,
                                    isSimTest = isSimTest
                                )
                            }
                        }
                    }

                    ACTION_SMS_DELIVERED -> {
                        if (isLastPart && partCount == 1 &&
                            entity.status in listOf(DispatchStatus.SENDING, DispatchStatus.SENT, DispatchStatus.SENT_UNCONFIRMED)
                        ) {
                            if (resultCode == Activity.RESULT_OK) {
                                dao.updateStatus(dispatchId, DispatchStatus.DELIVERED, null, now)
                                if (isSimTest) {
                                    SmsFailureNotifier.updateSimTestState(
                                        SimTestOutcome(
                                            state = SimTestState.DELIVERED_OK,
                                            dispatchId = dispatchId,
                                            targetPhone = entity.targetPhone,
                                            messageArabic = "تم التسليم للرقم المستهدف! الشريحة والرصيد والتوجيه يعملون بنسبة 100%.",
                                            errorCode = 0,
                                            timestampMs = now
                                        )
                                    )
                                }
                            } else {
                                val reason = "تعذر تسليم الرسالة للرقم المستهدف (رمز الشبكة: $resultCode)."
                                val targetPhone = entity.targetPhone
                                dao.updateStatus(dispatchId, DispatchStatus.FAILED, reason, now)
                                SmsFailureNotifier.reportFailure(
                                    context = context,
                                    dispatchId = dispatchId,
                                    targetPhone = targetPhone,
                                    errorCode = resultCode,
                                    reasonArabic = reason,
                                    isSimTest = isSimTest
                                )
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep receiver resilient
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun isTransientCarrierError(code: Int): Boolean {
        return code == SmsManager.RESULT_ERROR_NO_SERVICE ||
            code == SmsManager.RESULT_ERROR_RADIO_OFF
    }

    companion object {
        const val ACTION_SMS_SENT = "com.example.action.HISN_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.action.HISN_SMS_DELIVERED"
        const val EXTRA_DISPATCH_ID = "extra_dispatch_id"
        const val EXTRA_ATTEMPT = "extra_attempt"
        const val EXTRA_PART_COUNT = "extra_part_count"
        const val EXTRA_IS_LAST_PART = "extra_is_last_part"
        const val EXTRA_IS_SIM_TEST = "extra_is_sim_test"
    }
}
