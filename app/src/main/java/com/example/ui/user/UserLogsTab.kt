package com.example.ui.user

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.DispatchStatus
import com.example.data.DispatchStatusLabel
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import com.example.data.SmsDispatchEntity
import com.example.sms.HeldCapturePresenter
import com.example.sms.OperationalEventLog
import com.example.sms.SmsFailureNotifier
import com.example.ui.FormatUtils
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.userLogsSection(
    dispatches: List<SmsDispatchEntity>,
    filterIdx: Int,
    showAllLogs: Boolean,
    onFilterChange: (Int) -> Unit,
    onToggleShowAll: () -> Unit,
    onRetryDispatch: (Long) -> Unit,
    onClearHistory: () -> Unit
) {
    val isWaitingRow: (SmsDispatchEntity) -> Boolean = { row ->
        row.status == DispatchStatus.PENDING ||
            row.status == DispatchStatus.SENDING ||
            row.status == DispatchStatus.RETRY_SCHEDULED ||
            row.status == DispatchStatus.DEFERRED ||
            HeldCapturePresenter.isHeldCapture(row.status, row.errorReason)
    }
    val filtered = when (filterIdx) {
        1 -> dispatches.filter { it.status == DispatchStatus.SENT || it.status == DispatchStatus.DELIVERED }
        2 -> dispatches.filter {
            it.status == DispatchStatus.FAILED && !HeldCapturePresenter.isHeldCapture(it.status, it.errorReason)
        }
        3 -> dispatches.filter(isWaitingRow)
        else -> dispatches
    }
    val visibleItems = if (showAllLogs) filtered else filtered.take(10)
    val pendingCount = dispatches.count(isWaitingRow)
    val realFailedCount = dispatches.count {
        it.status == DispatchStatus.FAILED && !HeldCapturePresenter.isHeldCapture(it.status, it.errorReason)
    }

    item(key = "logs_maintenance_and_events") {
        MaintenanceAndEventLogCard(
            totalSavedMessages = dispatches.size,
            pendingCount = pendingCount
        )
    }

    item(key = "logs_header") {
        Card(
            colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
            border = BorderStroke(1.dp, ObsidianBorder),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.History, null, tint = EmeraldPrimary, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.logs_title, dispatches.size), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogFilterChip(stringResource(R.string.logs_filter_all), filterIdx == 0) { onFilterChange(0) }
                    LogFilterChip(stringResource(R.string.logs_filter_success), filterIdx == 1) { onFilterChange(1) }
                    LogFilterChip(
                        label = "${stringResource(R.string.logs_filter_failed)} ($realFailedCount)",
                        selected = filterIdx == 2,
                        isAlert = true
                    ) { onFilterChange(2) }
                    LogFilterChip(
                        label = "معلّق / محتجز ($pendingCount)",
                        selected = filterIdx == 3
                    ) { onFilterChange(3) }
                }

                if (visibleItems.isEmpty()) {
                    Text(
                        text = stringResource(if (dispatches.isEmpty()) R.string.logs_empty else R.string.logs_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                }
            }
        }
    }

    if (visibleItems.isNotEmpty()) {
        items(visibleItems, key = { "log_${it.id}" }) { item ->
            CompactDispatchCard(item = item, onRetry = { onRetryDispatch(item.id) })
        }
        if (filtered.size > 10) {
            item(key = "logs_more") {
                TextButton(
                    onClick = onToggleShowAll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = if (showAllLogs) stringResource(R.string.logs_hide_more) else stringResource(R.string.logs_show_all, filtered.size),
                        color = EmeraldBright,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun LogFilterChip(
    label: String,
    selected: Boolean,
    isAlert: Boolean = false,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = if (isAlert) CrimsonContainer else EmeraldContainer,
            selectedLabelColor = if (isAlert) CrimsonAlert else EmeraldBright,
            containerColor = ObsidianSurfaceElevated,
            labelColor = TextSecondary
        )
    )
}

@Composable
private fun CompactDispatchCard(
    item: SmsDispatchEntity,
    onRetry: () -> Unit
) {
    val isSimTest = item.matchedSection == SmsFailureNotifier.SECTION_SIM_TEST
    val isHeld = HeldCapturePresenter.isHeldCapture(item.status, item.errorReason)
    val statusLabel = if (isHeld) "محتجز" else DispatchStatusLabel.arabic(item.status, item.retryCount)
    val statusColor = when {
        isHeld -> AmberAccent
        item.status == DispatchStatus.DELIVERED -> EmeraldBright
        item.status == DispatchStatus.SENT -> EmeraldPrimary
        item.status == DispatchStatus.PENDING ||
            item.status == DispatchStatus.SENDING ||
            item.status == DispatchStatus.RETRY_SCHEDULED ||
            item.status == DispatchStatus.DEFERRED -> AmberAccent
        item.status == DispatchStatus.SENT_UNCONFIRMED -> AmberAccent
        else -> CrimsonAlert
    }
    val borderColor = when {
        isHeld -> AmberAccent.copy(alpha = 0.55f)
        item.status == DispatchStatus.FAILED -> CrimsonAlert.copy(alpha = 0.6f)
        else -> ObsidianBorder
    }
    val cardColor = if (isHeld) AmberContainer.copy(alpha = 0.45f) else ObsidianSurface
    val displayReason = HeldCapturePresenter.arabicReason(item.errorReason)
    val targetText = if (isSimTest) {
        stringResource(R.string.logs_test_target, item.targetPhone)
    } else {
        val dest = item.destinationLabel.ifBlank { item.targetPhone }.ifBlank {
            if (isHeld) "بانتظار وجهة" else "بدون وجهة"
        }
        "${item.originalSender} ← $dest"
    }

    Surface(
        color = cardColor,
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isHeld) "held_dispatch_card_${item.id}" else "dispatch_card_${item.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = targetText,
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = when {
                            isHeld -> Icons.Filled.Schedule
                            item.status == DispatchStatus.FAILED -> Icons.Filled.Error
                            else -> Icons.Filled.CheckCircle
                        },
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Text(
                text = item.messageBody,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = FormatUtils.formatDateTime(item.createdAtMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextMuted
                )
                if (isHeld && item.channel.isBlank()) {
                    Text(
                        text = "يتحول تلقائياً بعد الإعداد",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberAccent
                    )
                } else if (DispatchStatusLabel.canRetry(item.status)) {
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("retry_dispatch_button_${item.id}")
                    ) {
                        Text(
                            text = stringResource(R.string.action_retry_short),
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldBright
                        )
                    }
                }
            }
            if (displayReason.isNotBlank()) {
                Text(
                    text = displayReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isHeld) AmberAccent else CrimsonAlert
                )
            }
        }
    }
}

/**
 * Messages the queue ceiling took out, and the button that puts them back.
 *
 * A count with no way to act on it is its own dead end, and a shop that thinks it is receiving
 * everything when it is not is worse than one that knows it is behind. So the number is shown with
 * the reason and one action that requeues every one of them, in order.
 */
@Composable
fun UserNotDeliveredCard(count: Int, onRequeue: () -> Unit) {
    if (count <= 0) return

    Card(
        colors = CardDefaults.cardColors(containerColor = CrimsonContainer),
        border = BorderStroke(1.dp, CrimsonAlert.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("not_delivered_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(Icons.Filled.Warning, null, tint = CrimsonAlert, modifier = Modifier.size(16.dp))
                Text(
                    text = "رسائل مش وصلت ($count)",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
            }
            Text(
                text = "الطابور وصل حده الأقصى فاتشالت. نصها محفوظ عندنا، وترجيعها هيبعتها بالترتيب.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Button(
                onClick = onRequeue,
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonAlert, contentColor = ObsidianBg),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("requeue_not_delivered_button")
            ) {
                Text("رجّعها للطابور", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Messages that arrived while forwarding could not happen.
 *
 * This is the honest half of a silent failure: the app used to drop these messages and say
 * nothing, so a shop with an expired licence looked like a shop with no sales. Only the sender,
 * the time and the reason are shown. The text itself stays in the phone's own SMS inbox.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun UserMissedInboundCard(
    missed: List<MissedInboundEntity>,
    onClear: () -> Unit
) {
    if (missed.isEmpty()) return

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("missed_inbound_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = AmberAccent, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.missed_inbound_title, missed.size),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
            }

            Text(
                text = stringResource(R.string.missed_inbound_body),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            missed.take(5).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = row.sender,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = MissedReason.arabic(row.reason),
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberAccent
                        )
                    }
                    Text(
                        text = FormatUtils.formatDateTime(row.createdAtMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }

            if (missed.size > 5) {
                Text(
                    text = stringResource(R.string.missed_inbound_more, missed.size - 5),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MaintenanceAndEventLogCard(
    totalSavedMessages: Int,
    pendingCount: Int
) {
    val context = LocalContext.current
    LaunchedEffect(context) { OperationalEventLog.warm(context) }
    val events by OperationalEventLog.entries.collectAsStateWithLifecycle()
    val summary = remember(events, pendingCount) {
        OperationalEventLog.summarizeToday(events, pendingCount)
    }
    val dbSizeLabel = remember(totalSavedMessages) {
        val dbFile = context.getDatabasePath("hisn_sms_vault.db")
        val totalBytes = listOf(
            dbFile,
            File(dbFile.path + "-wal"),
            File(dbFile.path + "-shm")
        ).sumOf { if (it.exists()) it.length() else 0L }
        formatStorageSize(totalBytes)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("maintenance_event_log_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Filled.Storage, null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Text(
                        text = "الصيانة وسجل الأعطال",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                Text(
                    text = dbSizeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = EmeraldBright,
                    fontWeight = FontWeight.Bold
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SummaryStatChip("الرسائل المحفوظة", totalSavedMessages.toString(), EmeraldBright)
                SummaryStatChip("فشل اليوم", summary.failedToday.toString(), if (summary.failedToday > 0) CrimsonAlert else TextSecondary)
                SummaryStatChip("حُلّ تلقائياً", summary.autoResolvedToday.toString(), EmeraldPrimary)
                SummaryStatChip("منتظر", summary.pendingCount.toString(), if (summary.pendingCount > 0) AmberAccent else TextSecondary)
            }

            Text(
                text = "الحالة الحالية: ${summary.statusLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = if (summary.pendingCount > 0) AmberAccent else EmeraldBright,
                fontWeight = FontWeight.Medium
            )

            if (events.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.logs_cap_label, com.example.sms.OperationalEventLog.MAX_ENTRIES),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    events.take(5).forEach { entry ->
                        val badgeColor = when (entry.kind) {
                            OperationalEventLog.Kind.FAILURE -> CrimsonAlert
                            OperationalEventLog.Kind.RECOVERY -> EmeraldBright
                            OperationalEventLog.Kind.INFO -> AmberAccent
                        }
                        Surface(
                            color = ObsidianSurfaceElevated,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = entry.event,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = badgeColor,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = OperationalEventLog.formatTime(entry.timestampMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                }
                                Text(
                                    text = entry.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (entry.resolution.isNotBlank()) {
                                    Text(
                                        text = entry.resolution,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "لا توجد أعطال أو تغييرات شبكة مسجّلة حتى الآن.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }
    }
}

@Composable
private fun SummaryStatChip(label: String, value: String, accent: androidx.compose.ui.graphics.Color) {
    Surface(
        color = ObsidianSurfaceElevated,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(text = value, style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.Bold)
        }
    }
}

private fun formatStorageSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}

