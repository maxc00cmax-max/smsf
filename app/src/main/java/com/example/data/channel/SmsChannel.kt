// SmsManager throws several unchecked types depending on the carrier and the SIM state; the
// dispatch loop turns all of them into a retry rather than crashing the foreground service.
@file:Suppress("TooGenericExceptionCaught")

package com.example.data.channel

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.R
import com.example.data.ForwardedText
import com.example.data.SmsDispatchEntity
import com.example.sms.SimSendTargetLabel
import com.example.sms.SimSlotHelper
import com.example.sms.SmsFailureNotifier
import com.example.sms.SmsStatusReceiver

/**
 * The existing SMS send path, unchanged in behaviour, wrapped behind the channel interface so
 * the queue treats SMS and Telegram the same way.
 *
 * Accepted means the carrier took the message: the sent/delivered callbacks still own the
 * final status, exactly as before.
 */
class SmsChannel(
    private val context: Context,
    private val includeSenderHeader: Boolean
) : DispatchChannel {

    override val name: String = DispatchChannelNames.SMS

    override suspend fun send(item: SmsDispatchEntity): ChannelSendResult {
        if (item.targetPhone.count { it.isDigit() } !in 8..16) {
            return ChannelSendResult.Rejected("invalid_target_phone")
        }
        val isSimTest = item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
        // The row carries both: the SIM that received the message and the SIM the shop chose for
        // sending. Sending on the receiving SIM was the bug this fixes, so only the send choice is
        // read here.
        val activeSims = SimSlotHelper.getActiveSims(context)
        val subId = SimSendTargetLabel.resolve(item.sendSubscriptionId, activeSims)?.subscriptionId
            ?: return ChannelSendResult.Rejected("sim_unavailable")
        val smsManager = SimSlotHelper.resolveSmsManager(context, subId)

        val isSms = item.subscriptionId >= 0 ||
            item.dedupeHash.startsWith("sms:") ||
            item.dedupeHash.startsWith("sms_") ||
            item.dedupeHash.startsWith("inbox:")
        val typeLine = ForwardedText.typeLine(
            isSms = isSms,
            smsBox = item.originalSender,
            appName = item.matchedSection
        )
        val content = when {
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
        val delayed = item.retryCount > 0 || !item.errorReason.isNullOrBlank()
        val bodyToSend = ForwardedText.withSeparator(
            if (isSimTest) {
                content
            } else {
                val header = if (item.id > 0L) {
                    ForwardedText.headerLine(item.id, delayed = delayed, typeLine = typeLine)
                } else {
                    "${ForwardedText.marker(delayed)} $typeLine"
                }
                ForwardedText.append("$header\n$content", item.id, item.createdAtMs, delayed = delayed)
            }
        )

        return try {
            val parts = smsManager.divideMessage(bodyToSend)
            val partCount = parts.size.coerceAtLeast(1)
            val sentIntents = ArrayList<PendingIntent>(partCount)
            val deliveredIntents = ArrayList<PendingIntent>(partCount)
            val attempt = item.retryCount

            for (i in 0 until partCount) {
                val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_SENT
                    putExtra(SmsStatusReceiver.EXTRA_DISPATCH_ID, item.id)
                    data = Uri.parse("hisn-sms:${item.id}:$attempt:$i")
                    putExtra(SmsStatusReceiver.EXTRA_ATTEMPT, attempt)
                    putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, partCount)
                    putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, i)
                    putExtra(SmsStatusReceiver.EXTRA_IS_SIM_TEST, isSimTest)
                }
                val deliveredIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                    putExtra(SmsStatusReceiver.EXTRA_DISPATCH_ID, item.id)
                    data = Uri.parse("hisn-sms:${item.id}:$attempt:$i")
                    putExtra(SmsStatusReceiver.EXTRA_ATTEMPT, attempt)
                    putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, partCount)
                    putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, i)
                    putExtra(SmsStatusReceiver.EXTRA_IS_SIM_TEST, isSimTest)
                }
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        0,
                        sentIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
                deliveredIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        0,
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
            ChannelSendResult.Accepted
        } catch (_: Exception) {
            ChannelSendResult.Unconfirmed("unconfirmed_delivery")
        }
    }
}
