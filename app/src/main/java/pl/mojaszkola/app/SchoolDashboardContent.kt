package pl.mojaszkola.app

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.graphics.Bitmap
import androidx.compose.foundation.Image

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import java.util.UUID
import pl.mojaszkola.app.protocol.LibrusGrade
import pl.mojaszkola.app.protocol.LibrusHomework
import pl.mojaszkola.app.protocol.LibrusAttendanceSnapshot
import pl.mojaszkola.app.protocol.LibrusSchoolNotice
import pl.mojaszkola.app.protocol.LibrusTimetableWeek
import pl.mojaszkola.app.protocol.LibrusMailboxRingBuffer

import pl.mojaszkola.app.AdditionalLesson
import pl.mojaszkola.app.design.MojaSzkolaEmptyState
import pl.mojaszkola.app.design.MojaSzkolaSectionHeading

internal const val APP_AUTHOR = "Servitant"
internal const val APP_PROJECT_URL = "https://github.com/servitantgit/MojaSkola-releases"
internal const val APP_RELEASES_LATEST_URL = "https://github.com/servitantgit/MojaSkola-releases/releases/latest"

private fun createShareQrBitmap(content: String, size: Int = 720): Bitmap? = runCatching {
    val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { index ->
        val x = index % size
        val y = index / size
        if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

/** Removes insignificant decimal zeroes from numeric grade labels without changing their value. */
internal fun formatGradeValue(value: String): String {
    val trimmed = value.trim()
    if (!trimmed.matches(Regex("[+-]?\\d+(?:[.,]\\d*)?"))) return value
    return trimmed.replace(',', '.')
        .replace(Regex("(\\.\\d*?[1-9])0+$"), "$1")
        .replace(Regex("\\.0+$"), "")
        .removeSuffix(".")
}


@Composable
internal fun SchoolDashboardContent(
    restoredStatus: String?, restoredLocally: Boolean,
    timetable: LibrusTimetableWeek?, timetableLoading: Boolean, timetableStatus: String?,
    weekStart: String, currentWeekStart: String,
    grades: List<LibrusGrade>, gradesLoading: Boolean, gradesStatus: String?,
    homework: List<LibrusHomework>, homeworkLoading: Boolean, homeworkStatus: String?,
    announcements: List<LibrusSchoolNotice>, announcementsStatus: String?,
    attendance: LibrusAttendanceSnapshot?,
    profileStatus: String?, classStatus: String?,
    classMetadata: pl.mojaszkola.app.protocol.LibrusClassMetadata?,
    dashboardFreshness: Map<String, Long?>,
    timetableUpdatedAt: Long?,
    syncDiagnostics: List<SyncDiagnostic>,
    refreshingAll: Boolean,
    onRefreshAll: () -> Unit,
    onWeekChange: (String) -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onOpenTasks: (String) -> Unit,
    childName: String,
    selectedHomeworkKind: String,
    activeAccountId: String?,
    mailboxCacheRevision: Int,
    onLoadAdditionalLessons: suspend (String) -> List<AdditionalLesson>,
    onSaveAdditionalLessons: suspend (String, List<AdditionalLesson>) -> Unit,
    onLoadMessagesInbox: suspend (String) -> pl.mojaszkola.app.protocol.LibrusMessagesInboxResult,
    onLoadMessagesSent: suspend (String) -> pl.mojaszkola.app.protocol.LibrusMessagesInboxResult,
    onLoadMessageDetail: suspend (String, String, Boolean) -> pl.mojaszkola.app.protocol.LibrusMessagesDetailResult,
    onLoadCachedMessages: suspend (String, Boolean) -> List<pl.mojaszkola.app.protocol.LibrusMessageSummary>?,
    onLoadCachedMessageDetail: suspend (String, String, Boolean) -> pl.mojaszkola.app.protocol.LibrusMessageDetail?,
    onCachedMessagesFresh: suspend (String, Boolean) -> Boolean,
    onCachedMessageDetailFresh: suspend (String, String, Boolean) -> Boolean,
    onLoadMessageReceiverGroups: suspend (String) -> List<pl.mojaszkola.app.protocol.LibrusMessageReceiverGroup>,
    onLoadMessageReceivers: suspend (String, String) -> List<pl.mojaszkola.app.protocol.LibrusMessageReceiver>,
    onSendMessage: suspend (String, pl.mojaszkola.app.protocol.LibrusMessageSendRequest) -> pl.mojaszkola.app.protocol.LibrusMessagesSendResult,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    childThemeColorId: String,
    onChildThemeColorChange: (String) -> Unit
 ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        when (selectedTab) {
            0 -> OverviewContent(timetable, grades, homework, childName, restoredStatus, dashboardFreshness, onTabSelected, onOpenTasks)
            1 -> TimetableContent(timetable, homework, timetableLoading, timetableStatus, weekStart, currentWeekStart, onWeekChange, timetableUpdatedAt, activeAccountId, onLoadAdditionalLessons, onSaveAdditionalLessons)
            2 -> GradesContent(grades, gradesLoading, gradesStatus, classMetadata)
            3 -> if (selectedHomeworkKind == "announcements") {
                SchoolNoticesContent(announcements, refreshingAll, announcementsStatus)
            } else HomeworkContent(homework, homeworkLoading, homeworkStatus, selectedHomeworkKind)
            4 -> FrekwencjaContent(attendance)
            5 -> MailboxContent(activeAccountId, mailboxCacheRevision, onLoadMessagesInbox, onLoadMessagesSent, onLoadMessageDetail, onLoadCachedMessages, onLoadCachedMessageDetail, onCachedMessagesFresh, onCachedMessageDetailFresh, onLoadMessageReceiverGroups, onLoadMessageReceivers, onSendMessage)
            6 -> AccountSettingsContent(
                restoredStatus, restoredLocally, profileStatus, classStatus,
                dashboardFreshness, refreshingAll, onRefreshAll, syncDiagnostics, darkTheme, onDarkThemeChange, childThemeColorId, onChildThemeColorChange
            )
        }
    }
}

private enum class AttendanceSectionTab { ALL, ABSENCES, LATE, JUSTIFICATIONS }

@Composable
private fun FrekwencjaContent(snapshot: LibrusAttendanceSnapshot?) {
    val context = LocalContext.current
    var selectedSection by remember(snapshot) { mutableStateOf(AttendanceSectionTab.ALL) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MojaSzkolaSectionHeading(stringResource(R.string.frekwencja))
        if (snapshot == null) {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.attendance_not_loaded),
                    modifier = Modifier.padding(20.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Card(Modifier.weight(1f).height(116.dp).clickable {
                selectedSection = AttendanceSectionTab.ALL
            }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(snapshot.records.size.toString(), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.attendance_records_count), style = MaterialTheme.typography.labelSmall)
                    Text(
                        stringResource(if (selectedSection == AttendanceSectionTab.ALL) R.string.attendance_filter_active else R.string.attendance_filter_hint),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Card(Modifier.weight(1f).height(116.dp).clickable {
                selectedSection = AttendanceSectionTab.ABSENCES
            }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(snapshot.absenceCount.toString(), style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.attendance_absences_count), style = MaterialTheme.typography.labelSmall)
                    Text(
                        stringResource(if (selectedSection == AttendanceSectionTab.ABSENCES) R.string.attendance_filter_active else R.string.attendance_filter_hint),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Card(Modifier.weight(1f).height(116.dp).clickable {
                selectedSection = AttendanceSectionTab.LATE
            }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(snapshot.lateCount.toString(), style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.tertiary)
                    Text(stringResource(R.string.attendance_late_count), style = MaterialTheme.typography.labelSmall)
                    Text(
                        stringResource(if (selectedSection == AttendanceSectionTab.LATE) R.string.attendance_filter_active else R.string.attendance_filter_hint),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Card(Modifier.weight(1f).height(116.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(snapshot.unknownTypeCount.toString(), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.attendance_unknown_count), style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedSection == AttendanceSectionTab.ALL,
                onClick = { selectedSection = AttendanceSectionTab.ALL },
                label = { Text(stringResource(R.string.attendance_tab_all), maxLines = 1) }
            )
            FilterChip(
                selected = selectedSection == AttendanceSectionTab.ABSENCES,
                onClick = { selectedSection = AttendanceSectionTab.ABSENCES },
                label = { Text(stringResource(R.string.attendance_tab_absences), maxLines = 1) }
            )
            FilterChip(
                selected = selectedSection == AttendanceSectionTab.LATE,
                onClick = { selectedSection = AttendanceSectionTab.LATE },
                label = { Text(stringResource(R.string.attendance_tab_late), maxLines = 1) }
            )
            FilterChip(
                selected = selectedSection == AttendanceSectionTab.JUSTIFICATIONS,
                onClick = { selectedSection = AttendanceSectionTab.JUSTIFICATIONS },
                label = { Text(stringResource(R.string.attendance_justifications), maxLines = 1) }
            )
        }

        if (selectedSection == AttendanceSectionTab.JUSTIFICATIONS) {
            MojaSzkolaSectionHeading(stringResource(R.string.attendance_justifications))
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText(
                            "mojaszkola-attendance-diagnostic",
                            buildAttendanceJustificationDiagnostic(snapshot)
                        )
                    )
                    Toast.makeText(
                        context,
                        context.getString(R.string.attendance_diagnostic_copied),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.attendance_copy_diagnostic))
            }
            Text(
                stringResource(R.string.attendance_diagnostic_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when {
                !snapshot.justificationsAvailable -> Text(
                    stringResource(R.string.attendance_justifications_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                snapshot.justifications.isEmpty() -> Text(
                    stringResource(R.string.attendance_no_justifications),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> snapshot.justifications.forEach { justification ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(
                                    R.string.attendance_justification_dates,
                                    formatAttendanceDate(justification.dateFrom),
                                    formatAttendanceDate(justification.dateTo)
                                ),
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (justification.status.isNotBlank()) {
                                Text(
                                    stringResource(R.string.attendance_justification_status, justification.status),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (justification.lessons.isEmpty()) {
                                Text(
                                    stringResource(R.string.attendance_justification_lessons_not_provided),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                justification.lessons.forEach { lesson ->
                                    val lessonNumber = lesson.number?.let {
                                        stringResource(R.string.attendance_lesson_number, it)
                                    } ?: stringResource(R.string.attendance_lesson_unknown)
                                    Text(
                                        "${formatAttendanceDate(lesson.date)} · $lessonNumber",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val filter = when (selectedSection) {
                AttendanceSectionTab.ALL -> AttendanceFilter.ALL
                AttendanceSectionTab.ABSENCES -> AttendanceFilter.ABSENCES
                AttendanceSectionTab.LATE -> AttendanceFilter.LATE
                AttendanceSectionTab.JUSTIFICATIONS -> AttendanceFilter.ALL
            }
            val visibleRecords = filterAttendanceRecords(snapshot.records, filter)
            if (visibleRecords.isEmpty()) {
                val emptyMessage = when (filter) {
                    AttendanceFilter.ALL -> R.string.attendance_empty
                    AttendanceFilter.ABSENCES -> R.string.attendance_no_absences
                    AttendanceFilter.LATE -> R.string.attendance_no_late
                }
                Text(stringResource(emptyMessage), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                visibleRecords.groupBy { it.date }.forEach { (date, recordsForDate) ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(formatAttendanceDate(date), style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        recordsForDate.forEach { record ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(record.subject ?: stringResource(R.string.attendance_unknown_subject),
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    val lessonLabel = record.lessonNo?.let {
                                        stringResource(R.string.attendance_lesson_number, it)
                                    } ?: stringResource(R.string.attendance_lesson_unknown)
                                    Text(lessonLabel, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(record.typeName ?: stringResource(R.string.attendance_unknown_type),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (record.isPresenceKind == false) MaterialTheme.colorScheme.error
                                            else if (record.typeName?.trim()?.lowercase()?.startsWith("spóźn") == true ||
                                                record.typeName?.trim()?.lowercase()?.startsWith("spozn") == true)
                                                MaterialTheme.colorScheme.tertiary
                                            else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
internal fun buildAttendanceJustificationDiagnostic(snapshot: LibrusAttendanceSnapshot): String =
    buildString {
        appendLine("MojaSzkola attendance / justifications diagnostic")
        appendLine("attendanceRecords=${snapshot.records.size}")
        appendLine("absenceRecords=${snapshot.absenceCount}")
        appendLine("absenceRecordsByDateAndLesson:")
        snapshot.records
            .filter { it.isPresenceKind == false }
            .sortedWith(compareBy({ it.date }, { it.lessonNo ?: Int.MAX_VALUE }))
            .forEach { record ->
                appendLine("  date=${record.date}; lessonNo=${record.lessonNo ?: "null"}; type=${record.typeName ?: "unknown"}")
            }
        appendLine()
        appendLine("justificationsAvailable=${snapshot.justificationsAvailable}")
        appendLine("justificationsHttpStatus=${snapshot.justificationsHttpStatus ?: "null"}")
        appendLine("justificationsResponseContentType=${snapshot.justificationsResponseContentType ?: "null"}")
        appendLine("justificationsRawItemCount=${snapshot.justificationsRawItemCount}")
        appendLine("justificationsParsedItemCount=${snapshot.justifications.size}")
        appendLine("parsedJustifications:")
        snapshot.justifications.forEachIndexed { index, item ->
            appendLine("  item[$index] dateFrom=${item.dateFrom}; dateTo=${item.dateTo}; postDate=${item.postDate}; " +
                "status=${item.status}; justifiedAbsences=${item.justifiedAbsences ?: "null"}; " +
                "rawLessonsCount=${item.rawLessonsCount}; parsedLessonsCount=${item.lessons.size}")
            item.lessons.forEach { lesson ->
                appendLine("    parsedLesson date=${lesson.date}; number=${lesson.number ?: "null"}")
            }
            item.rawLessonEntries.forEachIndexed { index, raw ->
                appendLine("    rawLesson[$index]=$raw")
            }
        }
        appendLine()
        appendLine("rawJustificationItems:")
        snapshot.justificationsRawItems.forEach { appendLine(it) }
    }

private fun formatAttendanceDate(value: String): String =
    runCatching {
        LocalDate.parse(value.take(10)).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }.getOrElse { value }

@Composable
private fun AccountSettingsContent(
    restoredStatus: String?,
    restoredLocally: Boolean,
    profileStatus: String?,
    classStatus: String?,
    dashboardFreshness: Map<String, Long?>,
    refreshingAll: Boolean,
    onRefreshAll: () -> Unit,
    syncDiagnostics: List<SyncDiagnostic>,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    childThemeColorId: String,
    onChildThemeColorChange: (String) -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val selectedLanguage = AppLocale.language(context)
    var freshnessExpanded by remember { mutableStateOf(false) }
    var shareDialogVisible by remember { mutableStateOf(false) }
    val latestUpdateLabel = dashboardFreshness["sync"]?.let {
        stringResource(R.string.last_full_sync_at, formatFreshness(it))
    } ?: stringResource(R.string.never_updated)

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.more),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                stringResource(R.string.more_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            stringResource(R.string.synchronization_label),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            latestUpdateLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    restoredStatus ?: stringResource(if (restoredLocally) R.string.restored_local_data else R.string.saved_data_display),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                profileStatus?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                classStatus?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Button(
                    onClick = onRefreshAll,
                    enabled = !refreshingAll,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (refreshingAll) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (refreshingAll) stringResource(R.string.updating) else stringResource(R.string.sync_from_librus))
                }

                HorizontalDivider()

                Row(
                    Modifier.fillMaxWidth().clickable { freshnessExpanded = !freshnessExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.last_librus_update), fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        if (freshnessExpanded) stringResource(R.string.collapse) else stringResource(R.string.details_expand),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (freshnessExpanded) {
                    listOf(
                        stringResource(R.string.profile) to "profile",
                        stringResource(R.string.school_class) to "class",
                        stringResource(R.string.timetable) to "timetable",
                        stringResource(R.string.grades) to "grades",
                        stringResource(R.string.tasks) to "homework",
                        stringResource(R.string.school_notices) to "announcements",
                        stringResource(R.string.frekwencja) to "attendance"
                    ).forEach { (label, key) ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                dashboardFreshness[key]?.let { formatFreshness(it) } ?: stringResource(R.string.not_updated),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MojaSzkolaSectionHeading(stringResource(R.string.appearance))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (darkTheme) stringResource(R.string.dark_theme_enabled) else stringResource(R.string.light_theme_enabled),
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            stringResource(R.string.appearance),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { onDarkThemeChange(!darkTheme) }) {
                        Text(if (darkTheme) stringResource(R.string.enable_light_theme) else stringResource(R.string.enable_dark_theme))
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.child_theme_color), fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChildThemePalette.options.forEach { option ->
                        FilterChip(
                            selected = childThemeColorId == option.id,
                            onClick = { onChildThemeColorChange(option.id) },
                            label = { Text(stringResource(option.labelRes)) }
                        )
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MojaSzkolaSectionHeading(stringResource(R.string.settings_language))
                Text(
                    stringResource(R.string.language_settings_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = selectedLanguage == AppLocale.POLISH,
                        onClick = { AppLocale.setLanguage(context, AppLocale.POLISH) },
                        label = { Text(stringResource(R.string.language_polish_native)) }
                    )
                    FilterChip(
                        selected = selectedLanguage == AppLocale.UKRAINIAN,
                        onClick = { AppLocale.setLanguage(context, AppLocale.UKRAINIAN) },
                        label = { Text(stringResource(R.string.language_ukrainian_native)) }
                    )
                }
            }
        }

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier.size(52.dp).background(
                        MaterialTheme.colorScheme.secondaryContainer,
                        RoundedCornerShape(16.dp)
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Text("📚", style = MaterialTheme.typography.headlineSmall)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.about_app), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("MojaSzkola", fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.author_prefix) + APP_AUTHOR,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { uriHandler.openUri(APP_PROJECT_URL) }) {
                        Text(stringResource(R.string.project_page))
                    }
                    OutlinedButton(
                        onClick = { shareDialogVisible = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.share_app))
                    }
                }
            }
        }

        if (shareDialogVisible) {
            val qrBitmap = remember { createShareQrBitmap(APP_RELEASES_LATEST_URL) }
            AlertDialog(
                onDismissRequest = { shareDialogVisible = false },
                title = { Text(stringResource(R.string.share_app)) },
                text = {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        qrBitmap?.let { bitmap ->
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.share_app_qr_description),
                                modifier = Modifier.size(240.dp)
                            )
                        } ?: Text(stringResource(R.string.share_qr_unavailable))
                        Text(
                            APP_RELEASES_LATEST_URL,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, APP_RELEASES_LATEST_URL)
                            }
                            context.startActivity(
                                Intent.createChooser(sendIntent, context.getString(R.string.share_app))
                            )
                        }
                    ) {
                        Text(stringResource(R.string.share_link))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { shareDialogVisible = false }) {
                        Text(stringResource(R.string.close))
                    }
                }
            )
        }
    }
}


@Composable
private fun DaySummaryMetric(
    modifier: Modifier = Modifier,
    value: String,
    onClick: () -> Unit
) {
    Box(
        modifier
            .height(76.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 2
        )
    }
}

@Composable
private fun OverviewContent(
    timetable: LibrusTimetableWeek?,
    grades: List<LibrusGrade>,
    homework: List<LibrusHomework>,
    childName: String,
    restoredStatus: String?,
    dashboardFreshness: Map<String, Long?>,
    onOpenTab: (Int) -> Unit,
    onOpenTasks: (String) -> Unit
) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val todayLessons = timetable?.days?.get(today.toString()).orEmpty()
    var currentTime by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            currentTime = LocalTime.now()
        }
    }
    val lessonProgress = remember(todayLessons, currentTime) {
        calculateTodayLessonProgress(todayLessons, currentTime)
    }
    val substitutions = timetable?.days?.values?.flatten().orEmpty().count { it.substitution }
    val upcomingTasks = splitHomeworkItems(homework, nearestFirst = true).currentAndFuture.take(3)
    val latestGrades = sortGradesNewestFirst(grades).take(3)
    val updatedAt = dashboardFreshness.values.filterNotNull().maxOrNull()
    val firstName = childName.substringBefore(" ").ifBlank { stringResource(R.string.student_fallback) }
    val date = today.format(DateTimeFormatter.ofPattern("EEEE, dd MMMM yyyy", Locale.getDefault()))
        .replaceFirstChar { it.uppercase() }
    val lessonsCount = todayLessons.count { !it.cancelled }
    val homeworkCount = homework.count { parseHomeworkDate(it.date) == today && it.kind != "exam" }
    val examsCount = homework.count { parseHomeworkDate(it.date) == today && it.kind == "exam" }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // Today's summary replaces navigation shortcuts that duplicated the bottom bar.
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.home_day_summary),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        date,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        stringResource(R.string.greeting_prefix) + firstName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                    )
                }
                Text("📚", style = MaterialTheme.typography.headlineMedium)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DaySummaryMetric(
                    modifier = Modifier.weight(1f),
                    value = pluralStringResource(R.plurals.lesson_count, lessonsCount, lessonsCount),
                    onClick = { onOpenTab(1) }
                )
                DaySummaryMetric(
                    modifier = Modifier.weight(1f),
                    value = pluralStringResource(R.plurals.homework_count, homeworkCount, homeworkCount),
                    onClick = { onOpenTasks("homework") }
                )
                DaySummaryMetric(
                    modifier = Modifier.weight(1f),
                    value = pluralStringResource(R.plurals.exam_count, examsCount, examsCount),
                    onClick = { onOpenTasks("exam") }
                )
            }
        }

        // Today's schedule: make the lesson in progress the primary focus.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OverviewSectionTitle(
                stringResource(R.string.home_today_schedule),
                stringResource(R.string.timetable)
            ) { onOpenTab(1) }

            val currentLesson = lessonProgress.inProgress
            val upcomingLessons = lessonProgress.upcoming.take(2)

            if (currentLesson != null) {
                val currentTimeRange = listOf(currentLesson.start, currentLesson.end)
                    .filter { it.isNotBlank() }.joinToString("–")
                val currentDetails = listOf(currentLesson.room, currentLesson.teacher)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(22.dp))
                        .clickable { onOpenTab(1) }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.home_current_lesson),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            currentTimeRange,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        currentLesson.subject.ifBlank { stringResource(R.string.subject_prefix) },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (currentDetails.isNotBlank()) {
                        Text(
                            currentDetails,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                        )
                    }
                    if (currentLesson.substitution) {
                        Text(
                            stringResource(R.string.home_substitution_badge),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (upcomingLessons.isNotEmpty()) {
                Text(
                    stringResource(R.string.home_upcoming_lessons),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp)
                ) {
                    upcomingLessons.forEachIndexed { index, lesson ->
                        if (index > 0) HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        )
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenTab(1) }.padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(Modifier.width(54.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    lesson.start.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    lesson.end,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                Modifier.width(4.dp).height(38.dp).background(
                                    if (lesson.substitution) Color(0xFFE59A50)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                    RoundedCornerShape(4.dp)
                                )
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    lesson.subject.ifBlank { stringResource(R.string.subject_prefix) },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    listOf(lesson.room, lesson.teacher).filter { it.isNotBlank() }
                                        .joinToString(" · ").ifBlank { stringResource(R.string.home_lesson_details_missing) },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (lesson.substitution) {
                                Text(
                                    stringResource(R.string.home_substitution_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.Bold
                                )
                            } else if (lesson.cancelled) {
                                Text(
                                    stringResource(R.string.cancelled),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            if (currentLesson == null && upcomingLessons.isEmpty()) {
                MojaSzkolaEmptyState(
                    if (todayLessons.isEmpty()) stringResource(R.string.home_no_lessons)
                    else stringResource(R.string.home_no_upcoming_lessons)
                )
            }
        }

        // Local data status remains visible, but no longer dominates the page.
        Row(
            Modifier.fillMaxWidth().background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                RoundedCornerShape(15.dp)
            ).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val needsReauthorization = restoredStatus != null && listOf(
                R.string.librus_reauth_needed_local,
                R.string.session_missing_local_available,
                R.string.account_switched_reauth,
                R.string.librus_reauth_local_kept
            ).any { restoredStatus == context.getString(it) }
            Text(if (needsReauthorization) "⚠️" else "☁️")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    restoredStatus ?: stringResource(R.string.home_local_data_available),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    updatedAt?.let { stringResource(R.string.last_update_prefix) + formatFreshness(it) }
                        ?: stringResource(R.string.home_local_data_status),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (substitutions > 0) {
            Row(
                Modifier.fillMaxWidth().background(
                    Color(0xFFFFF2E6),
                    RoundedCornerShape(17.dp)
                ).clickable { onOpenTab(1) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("🔔", style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.timetable_changes),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF9A5A2D),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        stringResource(R.string.week_substitutions_summary, substitutions),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF946B4E)
                    )
                }
                Text("›", color = Color(0xFFB66C35), style = MaterialTheme.typography.headlineSmall)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewSectionTitle(
                stringResource(R.string.home_upcoming_tasks),
                stringResource(R.string.tasks)
            ) { onOpenTab(3) }
            if (upcomingTasks.isEmpty()) {
                MojaSzkolaEmptyState(stringResource(R.string.home_no_upcoming_tasks))
            } else {
                upcomingTasks.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().background(
                            MaterialTheme.colorScheme.surface,
                            RoundedCornerShape(18.dp)
                        ).clickable {
                            onOpenTasks(if (item.kind == "exam") "exam" else "homework")
                        }.padding(14.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        Box(
                            Modifier.size(38.dp).background(
                                if (item.kind == "exam") Color(0xFFECEBFF) else Color(0xFFFFF0E5),
                                RoundedCornerShape(13.dp)
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (item.kind == "exam") "📝" else "✏️")
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                item.subject.ifBlank { stringResource(R.string.home_other_subject) },
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                item.text,
                                maxLines = 2,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            formatHomeworkDateParts(item.date)?.let { (datePart, weekday) ->
                                Text(
                                    "$datePart · $weekday",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            } ?: item.date.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewSectionTitle(
                stringResource(R.string.home_recent_grades),
                stringResource(R.string.grades)
            ) { onOpenTab(2) }
            if (latestGrades.isEmpty()) {
                MojaSzkolaEmptyState(stringResource(R.string.home_no_grades))
            } else {
                Column(
                    Modifier.fillMaxWidth().background(
                        MaterialTheme.colorScheme.surface,
                        RoundedCornerShape(20.dp)
                    ).padding(horizontal = 14.dp)
                ) {
                    latestGrades.forEachIndexed { index, grade ->
                        if (index > 0) HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        )
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenTab(2) }.padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            val (gradeBackground, gradeForeground) = gradeColors(grade)
                            Box(
                                Modifier.size(42.dp).background(gradeBackground, RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    formatGradeValue(grade.value).ifBlank { "—" },
                                    color = gradeForeground,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    grade.subject.ifBlank { stringResource(R.string.home_other_subject) },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    listOf(grade.category, grade.date).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewShortcutTile(
    modifier: Modifier = Modifier,
    icon: String,
    label: String,
    onClick: () -> Unit
) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(horizontal = 13.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier.size(38.dp).background(
                MaterialTheme.colorScheme.primaryContainer,
                RoundedCornerShape(13.dp)
            ),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, style = MaterialTheme.typography.titleMedium)
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            minLines = 2
        )
    }
}

@Composable
private fun OverviewMetricCard(
    modifier: Modifier, icon: String, value: String, label: String, tint: Color, accent: Color, onClick: () -> Unit
) {
    Column(modifier.background(tint, RoundedCornerShape(18.dp)).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(icon, style = MaterialTheme.typography.titleMedium)
        Text(value, style = MaterialTheme.typography.headlineSmall, color = accent, fontWeight = FontWeight.ExtraBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF69758D), minLines = 2)
    }
}

@Composable
private fun OverviewSectionTitle(title: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground)
        TextButton(onClick = onClick) { Text(action, style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun TimetableLessonTimelineItem(
    lesson: pl.mojaszkola.app.protocol.LibrusTimetableLesson,
    isCurrent: Boolean,
    isLast: Boolean,
    hasHomework: Boolean,
    hasExam: Boolean,
    linkedHomeworkDescription: String,
    onClick: () -> Unit
) {
    val accent = when {
        isCurrent -> MaterialTheme.colorScheme.primary
        lesson.substitution -> MaterialTheme.colorScheme.tertiary
        lesson.cancelled -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outline
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(
            Modifier.width(55.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                lesson.start.ifBlank { "—" },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                lesson.end,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            lesson.number?.let {
                Text(
                    stringResource(R.string.lesson_number_prefix) + it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Column(
            Modifier.width(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(12.dp).background(accent, CircleShape))
            if (!isLast) {
                Box(
                    Modifier.padding(top = 3.dp).width(2.dp).height(82.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
        Column(
            Modifier.weight(1f)
                .background(
                    when {
                        isCurrent -> MaterialTheme.colorScheme.primaryContainer
                        lesson.cancelled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        lesson.substitution -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.surface
                    },
                    RoundedCornerShape(16.dp)
                )
                .border(
                    if (isCurrent) 2.dp else 1.dp,
                    if (isCurrent) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                    RoundedCornerShape(16.dp)
                )
                .clickable(onClick = onClick)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    lesson.subject.ifBlank { stringResource(R.string.unnamed_subject) },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isCurrent) {
                    Text(
                        stringResource(R.string.timetable_now),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else if (lesson.substitution) {
                    Text(
                        stringResource(R.string.lesson_substitution),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                } else if (lesson.cancelled) {
                    Text(
                        stringResource(R.string.cancelled),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            val details = listOf(
                lesson.room.takeIf { it.isNotBlank() }?.let { stringResource(R.string.short_room_prefix) + it },
                lesson.teacher.takeIf { it.isNotBlank() }
            ).filterNotNull().joinToString(" · ")
            if (details.isNotBlank()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (lesson.substitutionNote?.isNotBlank() == true) {
                Text(
                    lesson.substitutionNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            if (hasHomework || hasExam) {
                Row(
                    Modifier.semantics { contentDescription = linkedHomeworkDescription },
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasHomework) Text("✏️", style = MaterialTheme.typography.labelMedium)
                    if (hasExam) Text("📝", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun TimetableContent(
    timetable: LibrusTimetableWeek?, homework: List<LibrusHomework>, loading: Boolean, status: String?,
    weekStart: String, currentWeekStart: String, onWeekChange: (String) -> Unit,
    timetableUpdatedAt: Long?,
    activeAccountId: String?,
    onLoadAdditionalLessons: suspend (String) -> List<AdditionalLesson>,
    onSaveAdditionalLessons: suspend (String, List<AdditionalLesson>) -> Unit
) {
    val context = LocalContext.current
    var selectedLesson by remember { mutableStateOf<pl.mojaszkola.app.protocol.LibrusTimetableLesson?>(null) }
    var additionalLessons by remember(activeAccountId) { mutableStateOf(emptyList<AdditionalLesson>()) }
    var additionalLessonsLoading by remember(activeAccountId) { mutableStateOf(activeAccountId != null) }
    var additionalLessonsMessage by remember(activeAccountId) { mutableStateOf<String?>(null) }
    var additionalLessonsSaving by remember { mutableStateOf(false) }
    var showAdditionalLessonDialog by remember { mutableStateOf(false) }
    var editingAdditionalLessonId by remember { mutableStateOf<String?>(null) }
    var additionalLessonTitle by remember { mutableStateOf("") }
    var additionalLessonTeacher by remember { mutableStateOf("") }
    var additionalLessonPlace by remember { mutableStateOf("") }
    var additionalLessonWeekday by remember { mutableStateOf(DayOfWeek.MONDAY.value) }
    var additionalLessonFormError by remember { mutableStateOf<String?>(null) }
    var weekdayMenuExpanded by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(activeAccountId) {
        additionalLessons = emptyList()
        additionalLessonsMessage = null
        additionalLessonsLoading = activeAccountId != null
        val accountId = activeAccountId
        if (accountId != null) {
            try {
                additionalLessons = onLoadAdditionalLessons(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                additionalLessonsMessage = context.getString(R.string.additional_lessons_load_failed)
            } finally {
                additionalLessonsLoading = false
            }
        }
    }

    fun persistAdditionalLessons(updated: List<AdditionalLesson>) {
        val accountId = activeAccountId ?: return
        coroutineScope.launch {
            additionalLessonsSaving = true
            additionalLessonsMessage = null
            try {
                onSaveAdditionalLessons(accountId, updated)
                additionalLessons = updated
                showAdditionalLessonDialog = false
                additionalLessonFormError = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                additionalLessonsMessage = context.getString(R.string.additional_lesson_save_failed)
            } finally {
                additionalLessonsSaving = false
            }
        }
    }
    val monday = remember(weekStart) {
        runCatching { LocalDate.parse(weekStart) }.getOrElse { LocalDate.now().with(DayOfWeek.MONDAY) }
    }
    val today = LocalDate.now()
    val defaultSelectedDay = today.takeIf {
        !it.isBefore(monday) && !it.isAfter(monday.plusDays(6))
    } ?: monday
    var selectedDay by remember(weekStart) { mutableStateOf(defaultSelectedDay) }
    var clockNow by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(selectedDay) {
        while (true) {
            clockNow = LocalTime.now()
            delay(30_000)
        }
    }

    fun openAdditionalLessonEditor(lesson: AdditionalLesson?) {
        editingAdditionalLessonId = lesson?.id
        additionalLessonTitle = lesson?.title.orEmpty()
        additionalLessonTeacher = lesson?.teacher.orEmpty()
        additionalLessonPlace = lesson?.place.orEmpty()
        additionalLessonWeekday = lesson?.weekday ?: selectedDay.dayOfWeek.value
        additionalLessonFormError = null
        showAdditionalLessonDialog = true
    }
    val weekDates = (0L..6L).map(monday::plusDays)
    val dayLabels = weekDates.map { localizedWeekdayLabel(it.dayOfWeek, Locale.getDefault()) }
    val days = timetable?.days.orEmpty()
    val selectedLessons = days[selectedDay.toString()].orEmpty()
        .sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.start }))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            OutlinedButton(
                enabled = !loading,
                onClick = { runCatching { monday.minusWeeks(1).toString() }.getOrNull()?.let(onWeekChange) }
            ) { Text("‹") }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${monday.format(DateTimeFormatter.ofPattern("dd.MM"))} – ${monday.plusDays(6).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(
                    onClick = { onWeekChange(currentWeekStart) },
                    enabled = !loading && weekStart != currentWeekStart
                ) { Text(stringResource(R.string.current_week), style = MaterialTheme.typography.labelSmall) }
            }
            OutlinedButton(
                enabled = !loading,
                onClick = { runCatching { monday.plusWeeks(1).toString() }.getOrNull()?.let(onWeekChange) }
            ) { Text("›") }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    timetableUpdatedAt?.let { stringResource(R.string.last_update_prefix) + formatFreshness(it) } ?: stringResource(R.string.never_updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

        }
        if (loading) Text(stringResource(R.string.loading_timetable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { MojaSzkolaEmptyState(it) }

        Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                weekDates.forEachIndexed { index, date ->
                    FilterChip(
                        selected = selectedDay == date,
                        enabled = !loading,
                        onClick = { selectedDay = date },
                        label = {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(dayLabels[index], fontWeight = FontWeight.Bold)
                                Text(date.format(DateTimeFormatter.ofPattern("dd.MM")),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    )
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                "${dayLabels[weekDates.indexOf(selectedDay)]} · ${selectedDay.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                pluralStringResource(R.plurals.timetable_lessons_count, selectedLessons.size, selectedLessons.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (selectedDay == today) {
                            Text(
                                stringResource(R.string.today_label).replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    HorizontalDivider()
                    if (selectedLessons.isEmpty()) {
                        Text(
                            stringResource(R.string.no_school_lessons),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    selectedLessons.forEachIndexed { lessonIndex, lesson ->
                        val linkedHomework = homeworkForLesson(homework, lesson.date, lesson.subject, lesson.number)
                        val linkedHomeworkDescription = linkedHomework.map {
                            if (it.kind == "exam") context.getString(R.string.test) else context.getString(R.string.homework)
                        }.distinct().joinToString(", ")
                        val isCurrentLesson = selectedDay == LocalDate.now() &&
                            !lesson.cancelled &&
                            isLessonInProgress(lesson.start, lesson.end, clockNow)
                        TimetableLessonTimelineItem(
                            lesson = lesson,
                            isCurrent = isCurrentLesson,
                            isLast = lessonIndex == selectedLessons.lastIndex,
                            hasHomework = linkedHomework.any { it.kind == "homework" },
                            hasExam = linkedHomework.any { it.kind == "exam" },
                            linkedHomeworkDescription = linkedHomeworkDescription,
                            onClick = { selectedLesson = lesson }
                        )
                    }

                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.additional_lessons), fontWeight = FontWeight.SemiBold)
                        TextButton(enabled = activeAccountId != null && !additionalLessonsLoading && !additionalLessonsSaving,
                            onClick = { openAdditionalLessonEditor(null) }) { Text(stringResource(R.string.add_additional_lesson)) }
                    }
                    additionalLessonsMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (additionalLessonsLoading) {
                        Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val dayAdditionalLessons = additionalLessonsForWeekday(additionalLessons, selectedDay.dayOfWeek.value)
                        if (dayAdditionalLessons.isEmpty()) {
                            Text(stringResource(R.string.no_additional_lessons), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        dayAdditionalLessons.forEach { lesson ->
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(lesson.title, fontWeight = FontWeight.Medium)
                                    Text(stringResource(R.string.teacher_label) + lesson.teacher, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(stringResource(R.string.place_label) + lesson.place, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column {
                                    TextButton(enabled = !additionalLessonsSaving,
                                        onClick = { openAdditionalLessonEditor(lesson) }) { Text(stringResource(R.string.edit)) }
                                    TextButton(enabled = !additionalLessonsSaving,
                                        onClick = { persistAdditionalLessons(additionalLessons.filterNot { it.id == lesson.id }) }) {
                                        Text(stringResource(R.string.delete))
                                    }
                                }
                            }
                        }
                    }
                }
            }
    }
    if (showAdditionalLessonDialog) {
        AlertDialog(
            onDismissRequest = { if (!additionalLessonsSaving) showAdditionalLessonDialog = false },
            title = { Text(stringResource(if (editingAdditionalLessonId == null) R.string.add_additional_lesson else R.string.edit_additional_lesson)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.weekday), style = MaterialTheme.typography.labelMedium)
                    Box {
                        TextButton(onClick = { weekdayMenuExpanded = true }) {
                            Text(DayOfWeek.of(additionalLessonWeekday).getDisplayName(TextStyle.FULL, Locale.getDefault()))
                        }
                        DropdownMenu(expanded = weekdayMenuExpanded, onDismissRequest = { weekdayMenuExpanded = false }) {
                            DayOfWeek.values().forEach { day ->
                                DropdownMenuItem(
                                    text = { Text(day.getDisplayName(TextStyle.FULL, Locale.getDefault())) },
                                    onClick = { additionalLessonWeekday = day.value; weekdayMenuExpanded = false }
                                )
                            }
                        }
                    }
                    OutlinedTextField(value = additionalLessonTitle,
                        onValueChange = { additionalLessonTitle = it; additionalLessonFormError = null },
                        label = { Text(stringResource(R.string.additional_lesson_title)) }, singleLine = true, enabled = !additionalLessonsSaving)
                    OutlinedTextField(value = additionalLessonTeacher,
                        onValueChange = { additionalLessonTeacher = it; additionalLessonFormError = null },
                        label = { Text(stringResource(R.string.teacher)) }, singleLine = true, enabled = !additionalLessonsSaving)
                    OutlinedTextField(value = additionalLessonPlace,
                        onValueChange = { additionalLessonPlace = it; additionalLessonFormError = null },
                        label = { Text(stringResource(R.string.place)) }, singleLine = true, enabled = !additionalLessonsSaving)
                    additionalLessonFormError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(enabled = !additionalLessonsSaving && additionalLessonTitle.isNotBlank() &&
                    additionalLessonTeacher.isNotBlank() && additionalLessonPlace.isNotBlank(),
                    onClick = {
                        val lesson = AdditionalLesson(
                            id = editingAdditionalLessonId ?: UUID.randomUUID().toString(),
                            weekday = additionalLessonWeekday,
                            title = additionalLessonTitle.trim(),
                            teacher = additionalLessonTeacher.trim(),
                            place = additionalLessonPlace.trim()
                        )
                        val validationError = validateAdditionalLesson(lesson)
                        if (validationError != null) additionalLessonFormError = validationError
                        else {
                            val updated = if (editingAdditionalLessonId == null) additionalLessons + lesson
                                else additionalLessons.map { if (it.id == lesson.id) lesson else it }
                            persistAdditionalLessons(updated)
                        }
                    }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(enabled = !additionalLessonsSaving,
                    onClick = { showAdditionalLessonDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    selectedLesson?.let { lesson ->
        val linkedHomework = homeworkForLesson(homework, lesson.date, lesson.subject, lesson.number)
        AlertDialog(
            onDismissRequest = { selectedLesson = null },
            title = { Text(stringResource(R.string.lesson_details)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        listOf(lesson.number?.let { stringResource(R.string.lesson_number_prefix) + it }, formatDay(lesson.date),
                            listOf(lesson.start, lesson.end).filter { it.isNotBlank() }.joinToString("–").takeIf { it.isNotBlank() })
                            .filterNotNull().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lesson.cancelled) Text(stringResource(R.string.cancelled), color = MaterialTheme.colorScheme.error)
                    if (lesson.substitution) {
                        HorizontalDivider()
                        Text(stringResource(R.string.was), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.subject_prefix) + (lesson.originalSubject ?: stringResource(R.string.not_specified)))
                        Text(stringResource(R.string.teacher_label) + (lesson.originalTeacher ?: stringResource(R.string.not_specified)))
                        Text(stringResource(R.string.room_label) + (lesson.originalRoom ?: stringResource(R.string.not_specified)))
                        Text(stringResource(R.string.now), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                        Text(stringResource(R.string.subject_prefix) + lesson.subject)
                        Text(stringResource(R.string.teacher_label) + lesson.teacher.ifBlank { stringResource(R.string.not_specified) })
                        Text(stringResource(R.string.room_label) + lesson.room.ifBlank { stringResource(R.string.not_specified) })
                        lesson.substitutionNote?.takeIf { it.isNotBlank() }?.let { Text(stringResource(R.string.note_label) + it) }
                    } else {
                        Text(stringResource(R.string.subject_prefix) + lesson.subject)
                        Text(stringResource(R.string.teacher_label) + lesson.teacher.ifBlank { stringResource(R.string.not_specified) })
                        Text(stringResource(R.string.room_label) + lesson.room.ifBlank { stringResource(R.string.not_specified) })
                    }
                    if (linkedHomework.isNotEmpty()) {
                        HorizontalDivider()
                        Text(stringResource(R.string.lesson_assignments), fontWeight = FontWeight.SemiBold)
                        linkedHomework.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider()
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (item.kind == "exam") "📝" else "✏️")
                                Text(if (item.kind == "exam") stringResource(R.string.test) else stringResource(R.string.homework),
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                            Text(item.text, style = MaterialTheme.typography.bodyMedium)
                            if (item.kind == "exam" && (item.category.isNotBlank() || item.time.isNotBlank())) {
                                Text(listOf(item.category, item.time).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            item.teacher.takeIf { it.isNotBlank() }?.let {
                                Text(stringResource(R.string.teacher_label) + it, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedLesson = null }) { Text(stringResource(R.string.close)) } }
        )
    }
}
@Composable
private fun gradeColors(grade: LibrusGrade): Pair<Color, Color> = when (gradePercentage(grade)) {
    in 0..20 -> Color(0xFFFFE1E1) to Color(0xFFB3261E)
    in 21..40 -> Color(0xFFFFE8D6) to Color(0xFF9A4D00)
    in 41..60 -> Color(0xFFFFF4C2) to Color(0xFF775B00)
    in 61..80 -> Color(0xFFDDF1FF) to Color(0xFF075985)
    in 81..100 -> Color(0xFFDDF5E4) to Color(0xFF166534)
    else -> Color(0xFFE5E5E5) to Color(0xFF424242)
}

@Composable
private fun GradesContent(
    grades: List<LibrusGrade>,
    loading: Boolean,
    status: String?,
    classMetadata: pl.mojaszkola.app.protocol.LibrusClassMetadata?
) {
    var onlyCurrentWorkWeek by remember { mutableStateOf(false) }
    var selectedGrade by remember { mutableStateOf<LibrusGrade?>(null) }
    var selectedView by remember { mutableStateOf("subjects") }
    val today = LocalDate.now()
    val workWeek = currentWorkWeekRange(today)
    val visibleGrades = if (onlyCurrentWorkWeek) filterGradesAddedInCurrentWorkWeek(grades, today) else grades
    val subjectRows = visibleGrades
        .groupBy { it.subject.ifBlank { stringResource(R.string.other_subject) } }
        .toSortedMap()
    val newestFirst = sortGradesNewestFirst(visibleGrades)
    val monthRows = groupGradesByMonthNewestFirst(visibleGrades)
    val monthLocale = Locale(AppLocale.language(LocalContext.current))
    val periodRows = newestFirst.groupBy { grade -> gradeSemesterKey(grade, classMetadata).ifBlank { "unknown" } }
    val averageRows = grades.groupBy { grade -> gradeSemesterKey(grade, classMetadata).ifBlank { "unknown" } }
        .mapValues { (_, semesterGrades) -> calculateSubjectGradeAverages(semesterGrades) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        MojaSzkolaSectionHeading(stringResource(R.string.grades_by_subject))

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedView == "subjects",
                onClick = { selectedView = "subjects" },
                label = { Text(stringResource(R.string.grades_view_subjects)) }
            )
            FilterChip(
                selected = selectedView == "chronology",
                onClick = { selectedView = "chronology" },
                label = { Text(stringResource(R.string.grades_view_chronology)) }
            )
            FilterChip(
                selected = selectedView == "periods",
                onClick = { selectedView = "periods" },
                label = { Text(stringResource(R.string.grades_view_periods)) }
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = onlyCurrentWorkWeek,
                onClick = { onlyCurrentWorkWeek = !onlyCurrentWorkWeek },
                label = { Text(stringResource(R.string.added_this_week)) }
            )
            Text(
                visibleGrades.size.toString(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (onlyCurrentWorkWeek) {
            Text(
                stringResource(R.string.period_prefix) + "${workWeek.start.format(DateTimeFormatter.ofPattern("dd.MM"))} – ${workWeek.end.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        GradeColorLegend()

        if (loading) Text(stringResource(R.string.loading_grades), color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { MojaSzkolaEmptyState(it) }
        if (!loading && visibleGrades.isEmpty() && status.isNullOrBlank()) {
            MojaSzkolaEmptyState(stringResource(if (onlyCurrentWorkWeek) R.string.current_week_grades_none else R.string.grades_not_found))
        }

        when (selectedView) {
            "subjects" -> if (subjectRows.isNotEmpty()) {
                val rows = subjectRows.entries.toList()
                Card(Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().height(44.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.width(116.dp).height(44.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    stringResource(R.string.subject),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                Modifier.weight(1f).height(44.dp)
                                    .horizontalScroll(rememberScrollState())
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    stringResource(R.string.grades_oldest_first),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        rows.forEachIndexed { index, (subject, items) ->
                            Row(
                                Modifier.fillMaxWidth().height(68.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.width(116.dp).height(68.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        subject,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2
                                    )
                                }
                                Row(
                                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    sortGradesOldestFirst(items).forEach { grade ->
                                        val (gradeBackground, gradeForeground) = gradeColors(grade)
                                        Column(
                                            Modifier.width(56.dp).height(68.dp)
                                                .clickable { selectedGrade = grade }
                                                .padding(vertical = 5.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Box(
                                                Modifier.size(width = 46.dp, height = 38.dp)
                                                    .background(gradeBackground, RoundedCornerShape(11.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    formatGradeValue(grade.value).ifBlank { "—" },
                                                    color = gradeForeground,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                formatGradeShortDate(grade.date)
                                                    ?: formatGradeShortDate(grade.addedDate)
                                                    ?: "—",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            if (index < rows.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                )
                            }
                        }
                    }
                }
            }
            "chronology" -> monthRows.forEach { (month, items) ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            month?.format(DateTimeFormatter.ofPattern("LLLL yyyy", monthLocale))
                                ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(monthLocale) else it.toString() }
                                ?: stringResource(R.string.grade_period_unknown),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            items.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items.forEach { grade ->
                        GradeListRow(grade = grade, onClick = { selectedGrade = grade }, showSubject = true)
                    }
                }
            }
            "periods" -> averageRows.forEach { (period, rows) ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when (period) {
                            "first" -> stringResource(R.string.grade_period_first)
                            "second" -> stringResource(R.string.grade_period_second)
                            "unknown" -> stringResource(R.string.grade_period_unknown)
                            else -> period
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            rows.forEachIndexed { index, row ->
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(row.subject, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        if (row.gradeCount > 0) {
                                            Text(
                                                stringResource(R.string.grade_average_count, row.gradeCount),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (row.pointGradeCount > 0) {
                                            Text(
                                                stringResource(R.string.grade_point_average_count, row.pointGradeCount),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (row.gradeCount == 0 && row.pointGradeCount == 0) {
                                            Text(
                                                stringResource(R.string.grade_average_unavailable),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        row.average?.let {
                                            Text(
                                                String.format(Locale.getDefault(), "%.2f", it) + " / 100",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        row.pointAverage?.let {
                                            Text(
                                                formatGradeValue(String.format(Locale.getDefault(), "%.1f", it)) + "%",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (row.average == null && row.pointAverage == null) {
                                            Text("—", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (index != rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            }
                            if (rows.isEmpty()) {
                                Text(
                                    stringResource(R.string.grade_average_unavailable),
                                    Modifier.padding(14.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selectedGrade?.let { grade ->
        AlertDialog(
            onDismissRequest = { selectedGrade = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(grade.subject.ifBlank { stringResource(R.string.grade) }, modifier = Modifier.weight(1f))
                    val (gradeBackground, gradeForeground) = gradeColors(grade)
                    Box(Modifier.background(gradeBackground, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center) {
                        Text(formatGradeValue(grade.value).ifBlank { "—" }, color = gradeForeground, fontWeight = FontWeight.Bold)
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(stringResource(R.string.date_label) + grade.date.ifBlank { stringResource(R.string.not_specified) })
                    Text(stringResource(R.string.type_label) + grade.category.ifBlank { grade.sourceType })
                    if (grade.semester.isNotBlank()) Text(stringResource(R.string.semester_label) + grade.semester)
                    Text(stringResource(R.string.author_teacher_label) + grade.teacher.ifBlank { stringResource(R.string.not_specified) })
                    if (grade.comment.isNotBlank()) Text(stringResource(R.string.comment_label) + grade.comment)
                }
            },
            confirmButton = { TextButton(onClick = { selectedGrade = null }) { Text(stringResource(R.string.close)) } }
        )
    }
}

@Composable
private fun GradeListRow(
    grade: LibrusGrade,
    onClick: () -> Unit,
    showSubject: Boolean
) {
    val (gradeBackground, gradeForeground) = gradeColors(grade)
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.background(gradeBackground, RoundedCornerShape(10.dp)).size(width = 48.dp, height = 44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(formatGradeValue(grade.value).ifBlank { "—" }, color = gradeForeground,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (showSubject) Text(grade.subject.ifBlank { stringResource(R.string.other_subject) },
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(grade.category.ifBlank { grade.sourceType.ifBlank { stringResource(R.string.grade) } },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(
                grade.date.ifBlank { "—" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GradeColorLegend() {
    val entries = listOf(
        Triple(Color(0xFFFFE1E1), Color(0xFFB3261E), "0–20%"),
        Triple(Color(0xFFFFE8D6), Color(0xFF9A4D00), "21–40%"),
        Triple(Color(0xFFFFF4C2), Color(0xFF775B00), "41–60%"),
        Triple(Color(0xFFDDF1FF), Color(0xFF075985), "61–80%"),
        Triple(Color(0xFFDDF5E4), Color(0xFF166534), "81–100%")
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        entries.forEach { (background, foreground, label) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    Modifier.size(10.dp)
                        .background(background, CircleShape)
                        .border(1.dp, foreground.copy(alpha = 0.45f), CircleShape)
                )
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun HomeworkTypeSwitcher(
    items: List<LibrusHomework>,
    announcementsCount: Int,
    selectedKind: String,
    onSelected: (String) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedKind == "homework",
            onClick = { onSelected("homework") },
            label = { Text(stringResource(R.string.homework_tab_title)) }
        )
        FilterChip(
            selected = selectedKind == "exam",
            onClick = { onSelected("exam") },
            label = { Text(stringResource(R.string.exams_title)) }
        )
        FilterChip(
            selected = selectedKind == "announcements",
            onClick = { onSelected("announcements") },
            label = { Text(stringResource(R.string.school_notices)) }
        )
    }
}

@Composable
private fun HomeworkContent(
    items: List<LibrusHomework>,
    loading: Boolean,
    status: String?,
    selectedKind: String
) {
    var showPast by remember(selectedKind) { mutableStateOf(false) }
    var examsNearestFirst by remember(selectedKind) { mutableStateOf(true) }
    val selectedItems = items.filter { it.kind == selectedKind }
    val sections = splitHomeworkItems(
        selectedItems,
        nearestFirst = selectedKind != "exam" || examsNearestFirst
    )
    val title = if (selectedKind == "homework") stringResource(R.string.homework_title) else stringResource(R.string.exams_title)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MojaSzkolaSectionHeading(stringResource(R.string.homework_and_exams))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selectedKind == "exam") {
            OutlinedButton(
                onClick = { examsNearestFirst = !examsNearestFirst },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(if (examsNearestFirst) R.string.sort_nearest_first else R.string.sort_farthest_first))
            }
        }
        if (loading) Text(stringResource(R.string.loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { MojaSzkolaEmptyState(it) }
        if (!loading && selectedItems.isEmpty() && status.isNullOrBlank()) {
            MojaSzkolaEmptyState(stringResource(if (selectedKind == "homework") R.string.no_homework else R.string.exams_not_found))
        }
        sections.currentAndFuture.forEach { item -> HomeworkItemCard(item) }
        if (sections.past.isNotEmpty()) {
            TextButton(onClick = { showPast = !showPast }, modifier = Modifier.fillMaxWidth()) {
                Text(pluralStringResource(if (showPast) R.plurals.collapse_past_count else R.plurals.show_past_count, sections.past.size, sections.past.size))
            }
            if (showPast) sections.past.forEach { item -> HomeworkItemCard(item, past = true) }
        }
    }
}

@Composable
private fun SchoolNoticesContent(
    notices: List<LibrusSchoolNotice>,
    loading: Boolean,
    status: String?
) {
    val ordered = notices.sortedByDescending { it.creationDate }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MojaSzkolaSectionHeading(stringResource(R.string.school_notices))
        Text(
            stringResource(R.string.announcements_read_only_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (loading) Text(stringResource(R.string.announcements_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { MojaSzkolaEmptyState(it) }
        if (!loading && notices.isEmpty() && status.isNullOrBlank()) {
            MojaSzkolaEmptyState(stringResource(R.string.announcements_empty))
        }
        ordered.forEach { notice ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        notice.subject.ifBlank { stringResource(R.string.announcement_no_title) },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (notice.creationDate.isNotBlank()) {
                        Text(
                            stringResource(R.string.announcement_published, notice.creationDate.take(10)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        notice.content.ifBlank { stringResource(R.string.announcement_empty_body) },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val validity = listOfNotNull(
                        notice.startDate.takeIf { it.isNotBlank() }?.let { stringResource(R.string.announcement_valid_from, it.take(10)) },
                        notice.endDate.takeIf { it.isNotBlank() }?.let { stringResource(R.string.announcement_valid_until, it.take(10)) }
                    )
                    if (validity.isNotEmpty()) {
                        Text(validity.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        stringResource(if (notice.wasRead) R.string.announcement_read else R.string.announcement_unread),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeworkItemCard(item: LibrusHomework, past: Boolean = false) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).background(if (item.kind == "exam") MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Text(if (item.kind == "exam") "📝" else "✏️", style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.subject.ifBlank { stringResource(R.string.other_subject) }, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.fillMaxWidth())
                    Text(if (item.kind == "exam") stringResource(R.string.test) else stringResource(R.string.homework),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                formatHomeworkDateParts(item.date)?.let { (date, weekday) ->
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(date, style = MaterialTheme.typography.labelMedium,
                            color = if (past) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold)
                        Text(weekday, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } ?: item.date.takeIf { it.isNotBlank() }?.let { date ->
                    Text(date, style = MaterialTheme.typography.labelMedium,
                        color = if (past) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                }
            }
            Text(item.text, style = MaterialTheme.typography.bodyMedium)
            if (item.kind == "exam" && (item.category.isNotBlank() || item.time.isNotBlank())) {
                Text(listOf(item.category, item.time).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.teacher.isNotBlank()) Text(stringResource(R.string.teacher_label) + item.teacher, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
private fun lessonCountPhrase(count: Int): String = pluralStringResource(R.plurals.lesson_count, count, count)

private fun formatDay(raw: String): String {
    val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return raw
    val day = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
    return "$day, ${date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}"
}


@Composable
private fun formatFreshness(epochMillis: Long): String {
    val dateTime = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val dateLabel = when (dateTime.toLocalDate()) {
        today -> stringResource(R.string.today_label)
        today.minusDays(1) -> stringResource(R.string.yesterday_label)
        else -> dateTime.format(DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.getDefault()))
    }
    return stringResource(
        R.string.freshness_date_time,
        dateLabel,
        dateTime.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))
    )
}


@Composable
private fun SyncDiagnosticsCard(items: List<SyncDiagnostic>, networkLines: List<String>) {
    val context = LocalContext.current
    var expanded by remember(items, networkLines) { mutableStateOf(false) }
    val diagnosticText = buildList {
        items.forEach { item ->
            add("${item.accountLabel} · ${item.module} · ${item.code}")
            add(item.title)
            add(item.message)
            add(item.technicalDetails)
            add("")
        }
        if (networkLines.isNotEmpty()) {
            add("NETWORK / HTTP")
            addAll(networkLines)
        }
    }.joinToString("\n")
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.sync_diagnostics_title), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.sync_diagnostics_counts, items.size, networkLines.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(if (expanded) stringResource(R.string.collapse) else stringResource(R.string.details_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("mojaszkola-sync-diagnostics", diagnosticText))
                    Toast.makeText(context, context.getString(R.string.sync_diagnostics_copied), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = diagnosticText.isNotBlank()
            ) {
                Text(stringResource(R.string.sync_diagnostics_copy))
            }
            if (expanded) {
                items.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(R.string.error_prefix) + item.code + " · " + item.module, fontWeight = FontWeight.SemiBold)
                        Text(item.accountLabel, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.title, style = MaterialTheme.typography.bodyMedium)
                        Text(item.message, style = MaterialTheme.typography.bodySmall)
                        Text(item.technicalDetails, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (networkLines.isNotEmpty()) {
                    if (items.isNotEmpty()) HorizontalDivider()
                    Text("NETWORK / HTTP", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    networkLines.takeLast(120).forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}


internal fun localizedWeekdayLabel(day: DayOfWeek, locale: Locale): String =
    day.getDisplayName(TextStyle.SHORT, locale).uppercase(locale).replace(".", "")


internal fun additionalLessonsForWeekday(lessons: List<AdditionalLesson>, weekday: Int): List<AdditionalLesson> =
    lessons.filter { it.weekday == weekday }.sortedBy { it.title.lowercase(Locale.ROOT) }
