package com.example.sms

import com.example.core.TextCut
import android.content.Context
import android.provider.Telephony
import com.example.data.SectionMatchMode

data class SenderSuggestion(
    val senderAddress: String,
    val messageCount: Int,
    val latestTimestampMs: Long,
    val samplePreview: String
)

data class SectionAnalysisResult(
    val query: String,
    val mode: SectionMatchMode,
    val found: Boolean,
    val matchedCount: Int,
    val primaryMatchedSender: String?,
    val latestTimestampMs: Long?,
    val latestPreview: String?,
    val suggestions: List<SenderSuggestion>,
    val permissionError: Boolean = false
)

object SmsInboxAnalyzer {

    fun analyzeInboxForSection(
        context: Context,
        sectionQuery: String,
        mode: SectionMatchMode
    ): SectionAnalysisResult {
        if (!PermissionsHelper.hasSmsReadPermission(context)) {
            return SectionAnalysisResult(
                query = sectionQuery,
                mode = mode,
                found = false,
                matchedCount = 0,
                primaryMatchedSender = null,
                latestTimestampMs = null,
                latestPreview = null,
                suggestions = emptyList(),
                permissionError = true
            )
        }

        val trimmedQuery = sectionQuery.trim()
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )

        var matchedCount = 0
        var primarySender: String? = null
        var latestTs: Long? = null
        var latestPreview: String? = null

        val senderStats = LinkedHashMap<String, MutableSenderStat>()
        var scanned = 0

        runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)

                while (cursor.moveToNext() && scanned < 2000) {
                    scanned++
                    val address = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty().trim() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L

                    if (address.isNotBlank()) {
                        val stat = senderStats.getOrPut(address) {
                            MutableSenderStat(
                                address = address,
                                count = 0,
                                latestTs = date,
                                latestBody = TextCut.at(body, 80)
                            )
                        }
                        stat.count++
                        if (date > stat.latestTs) {
                            stat.latestTs = date
                            stat.latestBody = TextCut.at(body, 80)
                        }
                    }

                    if (mode != SectionMatchMode.ALL_SMS && trimmedQuery.isNotBlank()) {
                        if (SectionMatcher.matches(trimmedQuery, mode, address, body)) {
                            matchedCount++
                            if (primarySender == null && address.isNotBlank()) {
                                primarySender = address
                            }
                            if (latestTs == null || date > latestTs!!) {
                                latestTs = date
                                latestPreview = TextCut.at(body, 100)
                            }
                        }
                    }
                }
            }
        }

        val suggestions = if (trimmedQuery.isNotBlank()) {
            senderStats.values
                .map { stat ->
                    stat to SectionMatcher.similarityScore(trimmedQuery, stat.address)
                }
                .filter { (_, score) -> score >= 45 }
                .sortedWith(compareByDescending<Pair<MutableSenderStat, Int>> { it.second }.thenByDescending { it.first.count })
                .take(5)
                .map { (stat, _) ->
                    SenderSuggestion(
                        senderAddress = stat.address,
                        messageCount = stat.count,
                        latestTimestampMs = stat.latestTs,
                        samplePreview = stat.latestBody
                    )
                }
        } else {
            senderStats.values
                .sortedByDescending { it.latestTs }
                .take(6)
                .map { stat ->
                    SenderSuggestion(
                        senderAddress = stat.address,
                        messageCount = stat.count,
                        latestTimestampMs = stat.latestTs,
                        samplePreview = stat.latestBody
                    )
                }
        }

        val found = when (mode) {
            SectionMatchMode.ALL_SMS -> true
            else -> matchedCount > 0
        }

        return SectionAnalysisResult(
            query = trimmedQuery,
            mode = mode,
            found = found,
            matchedCount = if (mode == SectionMatchMode.ALL_SMS) scanned else matchedCount,
            primaryMatchedSender = primarySender,
            latestTimestampMs = latestTs,
            latestPreview = latestPreview,
            suggestions = suggestions,
            permissionError = false
        )
    }

    private data class MutableSenderStat(
        val address: String,
        var count: Int,
        var latestTs: Long,
        var latestBody: String
    )
}
