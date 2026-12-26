package com.example.core

import com.example.data.DispatchDestination

/**
 * A destination that cannot receive anything, named.
 *
 * Her روكت bot had both source switches off while it was enabled, so the only destination she had
 * matched nothing: messages were captured, held, and nothing said why. A destination that is switched
 * on but cannot match is the same silent dead end, so each one gets a sentence here and the sentence
 * is shown on its row, on the health card, and as the reason on a held message.
 */
object DestinationHealth {

    /** The facts the verdict needs, gathered from the destination and the phone. */
    data class Snapshot(
        val enabled: Boolean,
        val acceptSms: Boolean,
        val acceptNotifications: Boolean,
        val notificationPackages: Set<String>,
        val notificationPattern: String,
        val smsSectionFilter: String,
        val smsMatchModeAll: Boolean,
        val receiveSubId: Int,
        val availableSubIds: Set<Int>,
        val chatId: String,
        /** A blank per-bot filter inherits the global rule, so the global one decides. */
        val globalPackages: Set<String> = emptySet(),
        val globalPattern: String = "",
        val globalSmsSection: String = "",
        val globalSmsMatchModeAll: Boolean = false
    )

    data class Verdict(val code: String, val arabic: String)

    fun of(snapshot: Snapshot): Verdict? = when {
        !snapshot.enabled -> null
        !snapshot.acceptSms && !snapshot.acceptNotifications ->
            Verdict("both_sources_off", "البوت مقفول على المصدرين — مش هيستقبل حاجة")
        snapshot.chatId.isBlank() ->
            Verdict("chat_missing", "الشات مش متسجل — البوت مش هيعرف يبعت فين")
        snapshot.acceptNotifications &&
            snapshot.notificationPackages.isEmpty() &&
            snapshot.notificationPattern.isBlank() &&
            snapshot.globalPackages.isEmpty() &&
            snapshot.globalPattern.isBlank() ->
            Verdict(
                "notif_filter_impossible",
                "الإشعارات مفعّلة لكن مفيش تطبيقات ولا كلمة مفتاحية — مش هيمسك أي إشعار"
            )
        snapshot.acceptSms &&
            !snapshot.smsMatchModeAll &&
            snapshot.smsSectionFilter.isBlank() &&
            !snapshot.globalSmsMatchModeAll &&
            snapshot.globalSmsSection.isBlank() ->
            Verdict("sms_filter_blank", "فلتر SMS فاضي — مش هيطابق أي رسالة")
        snapshot.acceptSms &&
            snapshot.receiveSubId >= 0 &&
            snapshot.availableSubIds.isNotEmpty() &&
            snapshot.receiveSubId !in snapshot.availableSubIds ->
            Verdict("sim_missing", "الشريحة المختارة مش موجودة في الجهاز دلوقتي")
        else -> null
    }

    fun of(
        destination: DispatchDestination,
        availableSubIds: Set<Int>,
        config: com.example.data.ForwardingConfig? = null
    ): Verdict? = of(
        Snapshot(
            enabled = destination.enabled,
            acceptSms = destination.acceptSms,
            acceptNotifications = destination.acceptNotifications,
            notificationPackages = destination.notificationPackageFilter,
            notificationPattern = destination.notificationPatternFilter,
            smsSectionFilter = destination.smsSectionFilter,
            smsMatchModeAll = destination.smsMatchMode == com.example.data.SectionMatchMode.ALL_SMS,
            receiveSubId = destination.smsReceiveSubId,
            availableSubIds = availableSubIds,
            chatId = destination.chatId,
            globalPackages = config?.notificationPackages.orEmpty(),
            globalPattern = config?.notificationPattern.orEmpty(),
            globalSmsSection = config?.sectionName.orEmpty(),
            globalSmsMatchModeAll = config?.matchMode == com.example.data.SectionMatchMode.ALL_SMS
        )
    )

    /** One line for the health card, or null when every enabled destination can receive. */
    fun firstWarning(
        destinations: List<DispatchDestination>,
        availableSubIds: Set<Int>,
        config: com.example.data.ForwardingConfig? = null
    ): String? =
        destinations.firstNotNullOfOrNull { destination ->
            of(destination, availableSubIds, config)?.let { verdict ->
                val name = destination.label.ifBlank { destination.chatId }
                "$name: ${verdict.arabic}"
            }
        }
}
