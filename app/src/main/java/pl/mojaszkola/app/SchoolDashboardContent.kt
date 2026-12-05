package pl.mojaszkola.app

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import pl.mojaszkola.app.protocol.LibrusSchoolNotice
import pl.mojaszkola.app.protocol.LibrusMessagesResult
import pl.mojaszkola.app.protocol.LibrusMessageDetailResult
import pl.mojaszkola.app.protocol.LibrusMessageSummary
import pl.mojaszkola.app.protocol.LibrusMessageDetail
import pl.mojaszkola.app.protocol.LibrusMessageRecipient
import pl.mojaszkola.app.protocol.LibrusTimetableWeek

import pl.mojaszkola.app.AdditionalLesson

internal const val APP_AUTHOR = "Servitant"
internal const val APP_PROJECT_URL = "https://github.com/servitantgit/MojaSkola-releases"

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
    profileStatus: String?, classStatus: String?,
    dashboardFreshness: Map<String, Long?>,
    timetableUpdatedAt: Long?,
    syncDiagnostics: List<SyncDiagnostic>,
    refreshingAll: Boolean,
    onRefreshAll: () -> Unit,
    onWeekChange: (String) -> Unit,
    onRefreshTimetableWeek: () -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onLoadMessages: suspend (String) -> LibrusMessagesResult,
    onLoadSentMessages: suspend (String) -> LibrusMessagesResult,
    onOpenMessage: suspend (String, String) -> LibrusMessageDetailResult,
    onOpenSentMessage: suspend (String, String) -> LibrusMessageDetailResult,
    onReplyMessage: suspend (String, String, String) -> Boolean,
    onLoadMessageRecipients: suspend (String) -> List<LibrusMessageRecipient>,
    onSendMessage: suspend (String, LibrusMessageRecipient, String, String) -> Boolean,
    childName: String,
    selectedHomeworkKind: String,
    activeAccountId: String?,
    onLoadAdditionalLessons: suspend (String) -> List<AdditionalLesson>,
    onSaveAdditionalLessons: suspend (String, List<AdditionalLesson>) -> Unit,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    childThemeColorId: String,
    onChildThemeColorChange: (String) -> Unit
 ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        when (selectedTab) {
            0 -> OverviewContent(timetable, grades, homework, childName, restoredStatus, dashboardFreshness, onTabSelected)
            1 -> TimetableContent(timetable, homework, timetableLoading, timetableStatus, weekStart, currentWeekStart, onWeekChange, timetableUpdatedAt, onRefreshTimetableWeek, activeAccountId, onLoadAdditionalLessons, onSaveAdditionalLessons)
            2 -> GradesContent(grades, gradesLoading, gradesStatus)
            3 -> if (selectedHomeworkKind == "announcements") {
                SchoolNoticesContent(announcements, refreshingAll, announcementsStatus)
            } else HomeworkContent(homework, homeworkLoading, homeworkStatus, selectedHomeworkKind)
            4 -> MessagesContent(activeAccountId, onLoadMessages, onLoadSentMessages, onOpenMessage, onOpenSentMessage, onReplyMessage, onLoadMessageRecipients, onSendMessage)
            5 -> AccountSettingsContent(
                restoredStatus, restoredLocally, profileStatus, classStatus,
                dashboardFreshness, refreshingAll, onRefreshAll, syncDiagnostics, darkTheme, onDarkThemeChange, childThemeColorId, onChildThemeColorChange
            )
        }
    }
}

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
    var freshnessExpanded by remember(dashboardFreshness) { mutableStateOf(false) }
    val latestUpdate = dashboardFreshness.values.filterNotNull().maxOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (syncDiagnostics.isNotEmpty()) SyncDiagnosticsCard(syncDiagnostics)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeading(stringResource(R.string.synchronization_label))
                Text(
                    restoredStatus ?: if (restoredLocally) "Сесію відновлено локально. Дані можуть бути з кешу."
                    else "Відображаються збережені на пристрої дані.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                profileStatus?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                classStatus?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { freshnessExpanded = !freshnessExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.last_librus_update), fontWeight = FontWeight.SemiBold)
                        Text(
                            latestUpdate?.let { formatFreshness(it) } ?: stringResource(R.string.never_updated),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        if (freshnessExpanded) stringResource(R.string.collapse) else stringResource(R.string.details_expand),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (freshnessExpanded) {
                    listOf(stringResource(R.string.profile) to "profile", stringResource(R.string.school_class) to "class", stringResource(R.string.timetable) to "timetable",
                        stringResource(R.string.grades) to "grades", stringResource(R.string.tasks) to "homework").forEach { (label, key) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall)
                            Text(
                                dashboardFreshness[key]?.let { formatFreshness(it) } ?: stringResource(R.string.not_updated),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Button(onClick = onRefreshAll, enabled = !refreshingAll, modifier = Modifier.fillMaxWidth()) {
                    Text(if (refreshingAll) stringResource(R.string.updating) else stringResource(R.string.sync_from_librus))
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeading(stringResource(R.string.appearance))
                Text(
                    if (darkTheme) stringResource(R.string.dark_theme_enabled) else stringResource(R.string.light_theme_enabled),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { onDarkThemeChange(!darkTheme) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (darkTheme) stringResource(R.string.enable_light_theme) else stringResource(R.string.enable_dark_theme))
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

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeading(stringResource(R.string.settings_language))
                Text(stringResource(R.string.language_settings_description), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedLanguage == AppLocale.POLISH,
                        onClick = { AppLocale.setLanguage(context, AppLocale.POLISH) },
                        label = { Text("Polski") }
                    )
                    FilterChip(
                        selected = selectedLanguage == AppLocale.UKRAINIAN,
                        onClick = { AppLocale.setLanguage(context, AppLocale.UKRAINIAN) },
                        label = { Text("Українська") }
                    )
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(stringResource(R.string.about_app))
                Text("MojaSzkola", fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.author_prefix) + APP_AUTHOR, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { uriHandler.openUri(APP_PROJECT_URL) }) {
                    Text(stringResource(R.string.project_page))
                }
            }
        }
    }
}


@Composable
private fun MessagesContent(
    accountId: String?,
    onLoadMessages: suspend (String) -> LibrusMessagesResult,
    onLoadSentMessages: suspend (String) -> LibrusMessagesResult,
    onOpenMessage: suspend (String, String) -> LibrusMessageDetailResult,
    onOpenSentMessage: suspend (String, String) -> LibrusMessageDetailResult,
    onReplyMessage: suspend (String, String, String) -> Boolean,
    onLoadMessageRecipients: suspend (String) -> List<LibrusMessageRecipient>,
    onSendMessage: suspend (String, LibrusMessageRecipient, String, String) -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedFolder by remember(accountId) { mutableStateOf("inbox") }
    var messages by remember(accountId) { mutableStateOf<List<LibrusMessageSummary>>(emptyList()) }
    var unreadCount by remember(accountId) { mutableStateOf<Int?>(null) }
    var selectedMessage by remember(accountId) { mutableStateOf<LibrusMessageDetail?>(null) }
    var loading by remember(accountId) { mutableStateOf(false) }
    var detailLoading by remember(accountId) { mutableStateOf(false) }
    var status by remember(accountId) { mutableStateOf<String?>(null) }
    var cacheNotice by remember(accountId) { mutableStateOf(false) }
    var technicalDiagnostic by remember(accountId) { mutableStateOf<String?>(null) }
    var replyText by remember(accountId) { mutableStateOf("") }
    var replyMode by remember(accountId) { mutableStateOf(false) }
    var replySending by remember(accountId) { mutableStateOf(false) }
    var replyStatus by remember(accountId) { mutableStateOf<String?>(null) }
    var composing by remember(accountId) { mutableStateOf(false) }
    var recipients by remember(accountId) { mutableStateOf<List<LibrusMessageRecipient>>(emptyList()) }
    var selectedRecipient by remember(accountId) { mutableStateOf<LibrusMessageRecipient?>(null) }
    var recipientMenuExpanded by remember(accountId) { mutableStateOf(false) }
    var recipientsLoading by remember(accountId) { mutableStateOf(false) }
    var newSubject by remember(accountId) { mutableStateOf("") }
    var newBody by remember(accountId) { mutableStateOf("") }
    var newMessageSending by remember(accountId) { mutableStateOf(false) }
    var composeStatus by remember(accountId) { mutableStateOf<String?>(null) }

    fun refreshInbox() {
        val id = accountId ?: return
        if (loading) return
        scope.launch {
            loading = true
            status = null
            technicalDiagnostic = null
            try {
                when (val result = if (selectedFolder == "sent") onLoadSentMessages(id) else onLoadMessages(id)) {
                    is LibrusMessagesResult.Success -> {
                        messages = result.messages
                        unreadCount = result.unreadCount
                        cacheNotice = result.fromCache
                        technicalDiagnostic = result.diagnostic
                        if (result.messages.isEmpty()) status = if (selectedFolder == "sent") "Надісланих повідомлень немає." else context.getString(R.string.messages_empty)
                    }
                    is LibrusMessagesResult.Failure -> {
                        status = context.getString(R.string.messages_unavailable)
                        technicalDiagnostic = result.diagnostic
                    }
                    LibrusMessagesResult.Unauthorized -> status = context.getString(R.string.messages_auth_required)
                    LibrusMessagesResult.Unavailable -> status = context.getString(R.string.messages_unavailable)
                    LibrusMessagesResult.Unknown -> status = context.getString(R.string.messages_unknown)
                }
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(accountId, selectedFolder) { refreshInbox() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (composing) {
            TextButton(onClick = { composing = false; newSubject = ""; newBody = ""; composeStatus = null }) {
                Text("‹  Назад до скриньки")
            }
            SectionHeading("Нове повідомлення")
            OutlinedButton(
                onClick = { recipientMenuExpanded = true },
                enabled = !recipientsLoading && recipients.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(selectedRecipient?.let { "${it.name} · ${it.group}" } ?: if (recipientsLoading) "Завантаження адресатів…" else "Оберіть адресата")
            }
            DropdownMenu(expanded = recipientMenuExpanded, onDismissRequest = { recipientMenuExpanded = false }) {
                recipients.forEach { recipient ->
                    DropdownMenuItem(
                        text = { Text("${recipient.name} · ${recipient.group}") },
                        onClick = { selectedRecipient = recipient; recipientMenuExpanded = false }
                    )
                }
            }
            OutlinedTextField(
                value = newSubject,
                onValueChange = { newSubject = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Тема") },
                singleLine = true
            )
            OutlinedTextField(
                value = newBody,
                onValueChange = { newBody = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Текст повідомлення") },
                minLines = 5
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !newMessageSending && selectedRecipient != null && newSubject.isNotBlank() && newBody.isNotBlank(),
                    onClick = {
                        val id = accountId ?: return@Button
                        val recipient = selectedRecipient ?: return@Button
                        scope.launch {
                            newMessageSending = true
                            composeStatus = null
                            try {
                                val sent = onSendMessage(id, recipient, newSubject, newBody)
                                composeStatus = if (sent) "Повідомлення надіслано." else "Не вдалося підтвердити надсилання."
                                if (sent) {
                                    composing = false
                                    val alreadyOnSentFolder = selectedFolder == "sent"
                                    selectedFolder = "sent"
                                    newSubject = ""
                                    newBody = ""
                                    if (alreadyOnSentFolder) refreshInbox()
                                }
                            } finally { newMessageSending = false }
                        }
                    }
                ) { Text(if (newMessageSending) "Надсилання…" else "Надіслати") }
                TextButton(onClick = { composing = false; newSubject = ""; newBody = ""; composeStatus = null }) {
                    Text("Скасувати")
                }
            }
            composeStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } else if (selectedMessage == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SectionHeading(stringResource(R.string.messages_title))
                    unreadCount?.let {
                        Text(stringResource(R.string.messages_unread_count, it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedButton(
                    onClick = {
                        val id = accountId ?: return@OutlinedButton
                        composing = true
                        composeStatus = null
                        recipientsLoading = true
                        scope.launch {
                            try {
                                recipients = onLoadMessageRecipients(id)
                                if (recipients.isNotEmpty()) selectedRecipient = recipients.first()
                                else composeStatus = "Не вдалося завантажити список адресатів."
                            } finally { recipientsLoading = false }
                        }
                    },
                    enabled = !loading && accountId != null
                ) { Text("Нове") }
                OutlinedButton(onClick = ::refreshInbox, enabled = !loading && accountId != null) {
                    Text(if (loading) stringResource(R.string.loading) else stringResource(R.string.messages_refresh))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedFolder == "inbox",
                    onClick = { if (selectedFolder != "inbox") { selectedFolder = "inbox"; messages = emptyList(); status = null } },
                    label = { Text("Вхідні") }
                )
                FilterChip(
                    selected = selectedFolder == "sent",
                    onClick = { if (selectedFolder != "sent") { selectedFolder = "sent"; messages = emptyList(); status = null } },
                    label = { Text("Надіслані") }
                )
            }
            if (cacheNotice) {
                Text(stringResource(R.string.messages_cache),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            status?.let { EmptyState(it) }
            technicalDiagnostic?.let {
                Text(stringResource(R.string.messages_diagnostic, it), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            messages.forEach { message ->
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = !detailLoading) {
                        val id = accountId ?: return@clickable
                        scope.launch {
                            detailLoading = true
                            status = null
                            try {
                                when (val result = if (selectedFolder == "sent") onOpenSentMessage(id, message.id) else onOpenMessage(id, message.id)) {
                                    is LibrusMessageDetailResult.Success -> {
                                        selectedMessage = result.message
                                        if (message.isUnread) unreadCount = unreadCount?.let { (it - 1).coerceAtLeast(0) }
                                        messages = messages.map {
                                            if (it.id == message.id) it.copy(readAt = result.message.readAt ?: it.sentAt) else it
                                        }
                                    }
                                    LibrusMessageDetailResult.Unauthorized -> status = context.getString(R.string.messages_auth_required)
                                    LibrusMessageDetailResult.Unavailable -> status = context.getString(R.string.messages_open_failed)
                                    LibrusMessageDetailResult.Unknown -> status = context.getString(R.string.messages_unknown)
                                }
                            } finally {
                                detailLoading = false
                            }
                        }
                    }
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(message.sender.ifBlank { if (selectedFolder == "sent") "Одержувач" else context.getString(R.string.messages_unknown_sender) },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (message.isUnread) FontWeight.Bold else FontWeight.Medium)
                            if (message.isUnread) {
                                Text(stringResource(R.string.messages_unread_label),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(message.subject.ifBlank { context.getString(R.string.messages_no_subject) },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold)
                        if (message.preview.isNotBlank()) {
                            Text(message.preview, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(message.sentAt, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (message.hasAttachments) Text("📎", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (loading && messages.isEmpty()) Text(stringResource(R.string.messages_loading))
        } else {
            val message = selectedMessage!!
            TextButton(onClick = { selectedMessage = null }) {
                Text("‹  " + stringResource(R.string.messages_back))
            }
            SectionHeading(message.subject.ifBlank { stringResource(R.string.messages_no_subject) })
            Text(if (selectedFolder == "sent") "Кому: ${message.sender}" else stringResource(R.string.messages_from, message.sender),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.messages_date, message.sentAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Text(message.body.ifBlank { context.getString(R.string.messages_empty_body) },
                style = MaterialTheme.typography.bodyMedium)
            if (message.hasAttachments) {
                Text(stringResource(R.string.messages_attachments_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selectedFolder == "inbox") {
                if (!replyMode) {
                    OutlinedButton(onClick = { replyMode = true; replyStatus = null }) {
                        Text("Відповісти")
                    }
                } else {
                    OutlinedTextField(
                        value = replyText,
                        onValueChange = { replyText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Текст відповіді") },
                        minLines = 3
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !replySending && replyText.isNotBlank() && accountId != null,
                            onClick = {
                                val id = accountId ?: return@Button
                                scope.launch {
                                    replySending = true
                                    replyStatus = null
                                    try {
                                        val sent = onReplyMessage(id, message.id, replyText)
                                        replyStatus = if (sent) "Відповідь надіслано." else "Не вдалося надіслати відповідь."
                                        if (sent) { replyText = ""; replyMode = false }
                                    } finally { replySending = false }
                                }
                            }
                        ) { Text(if (replySending) "Надсилання…" else "Надіслати") }
                        TextButton(onClick = { replyMode = false; replyText = ""; replyStatus = null }) {
                            Text("Скасувати")
                        }
                    }
                }
                replyStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (detailLoading) Text(stringResource(R.string.messages_loading))
    }
}

@Composable
internal fun DashboardNavigationBar(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    val tabs = listOf(
        Triple("Головна", "🏠", 0),
        Triple("Розклад", "🗓️", 1),
        Triple("Оцінки", "⭐", 2),
        Triple("Завдання", "📚", 3),
        Triple(stringResource(R.string.messages_tab), "✉️", 4),
        Triple("Ще", "⚙️", 5)
    )
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        tabs.forEach { (label, icon, index) ->
            NavigationBarItem(
                selected = selectedTab == index,
                onClick = { onTabSelected(index) },
                icon = { Text(icon, style = MaterialTheme.typography.titleMedium) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                alwaysShowLabel = true,
                modifier = Modifier.semantics { contentDescription = label }
            )
        }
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
    onOpenTab: (Int) -> Unit
) {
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
    val homeworkOnly = homework.filter { it.kind == "homework" }
    val upcoming = splitHomeworkItems(homeworkOnly).currentAndFuture.sortedBy { it.date.ifBlank { "9999" } }
    val latestGrades = sortGradesNewestFirst(grades).take(3)
    val needsLogin = restoredStatus?.contains("потрібен повторний вхід", ignoreCase = true) == true
    val updatedAt = dashboardFreshness.values.filterNotNull().maxOrNull()
    val firstName = childName.substringBefore(" ").ifBlank { stringResource(R.string.student_fallback) }
    val date = today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()))

    Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Привіт, $firstName! 👋", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground)
                Text(date.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.size(46.dp).background(Color(0xFFE8EBFF), RoundedCornerShape(15.dp)),
                contentAlignment = Alignment.Center) { Text("🎒", style = MaterialTheme.typography.titleLarge) }
        }

        Box(Modifier.fillMaxWidth().background(
            Brush.linearGradient(listOf(Color(0xFF596CF4), Color(0xFF7888FF), Color(0xFF9A91F2))),
            RoundedCornerShape(26.dp)
        )) {
            Box(Modifier.align(Alignment.TopEnd).size(140.dp)
                .background(Color.White.copy(alpha = 0.09f), CircleShape))
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ПЛАН НА СЬОГОДНІ", color = Color(0xFFE2E6FF),
                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        todayLessons.isEmpty() -> "Перевір розклад і завдання на цей тиждень."
                        lessonProgress.inProgress != null -> {
                            val subject = lessonProgress.inProgress.subject
                            if (lessonProgress.upcoming.isEmpty()) {
                                stringResource(R.string.current_lesson_last, subject)
                            } else {
                                stringResource(R.string.current_lesson_more, subject,
                                    lessonCountPhrase(lessonProgress.upcoming.size))
                            }
                        }
                        lessonProgress.upcoming.isNotEmpty() -> {
                            val next = lessonProgress.upcoming.first()
                            val start = next.start.takeIf { it.isNotBlank() }
                            if (start == null) stringResource(R.string.next_lesson, next.subject)
                            else stringResource(R.string.next_lesson_with_time, next.subject, start)
                        }
                        lessonProgress.completedCount > 0 -> "Усі заплановані уроки вже минули. Час відпочити!"
                        else -> "Сьогодні немає активних занять."
                    },
                    style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.ExtraBold
                )
                Row(Modifier.padding(top = 4.dp).background(Color.White, RoundedCornerShape(13.dp))
                    .clickable { onOpenTab(1) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("Відкрити розклад  ↗", color = Color(0xFF4F61DB),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(Modifier.fillMaxWidth().background(
            if (needsLogin) Color(0xFFFFF1E6) else Color(0xFFEAF7F1), RoundedCornerShape(15.dp)
        ).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(if (needsLogin) "⚠️" else "☁️")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (needsLogin) "Потрібен вхід для синхронізації" else "Твої дані збережені на пристрої",
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = if (needsLogin) Color(0xFF9A5A2D) else Color(0xFF287B61))
                Text(updatedAt?.let { "Останнє оновлення: ${formatFreshness(it)}" }
                    ?: "Показуємо доступні локальні дані",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (substitutions > 0) {
            Row(Modifier.fillMaxWidth().background(Color(0xFFFFF2E6), RoundedCornerShape(17.dp))
                .clickable { onOpenTab(1) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🔔", style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Є зміни у розкладі", fontWeight = FontWeight.Bold,
                        color = Color(0xFF9A5A2D), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.week_substitutions_summary, substitutions),
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF946B4E))
                }
                Text("›", color = Color(0xFFB66C35), style = MaterialTheme.typography.headlineSmall)
            }
        }

        OverviewSectionTitle("Останні оцінки", "Усі оцінки") { onOpenTab(2) }
        if (latestGrades.isEmpty()) EmptyState("Оцінок поки немає або вони ще не завантажені.")
        else Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp)) {
            latestGrades.forEachIndexed { index, grade ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                Row(Modifier.fillMaxWidth().clickable { onOpenTab(2) }.padding(vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    val (gradeBackground, gradeForeground) = gradeColors(grade)
                    Box(Modifier.size(42.dp).background(gradeBackground, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center) {
                        Text(formatGradeValue(grade.value).ifBlank { "—" }, color = gradeForeground,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(grade.subject.ifBlank { "Без назви предмета" },
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(listOf(grade.category, grade.date).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        OverviewSectionTitle("Найближчі завдання", "Усі завдання") { onOpenTab(3) }
        if (upcoming.isEmpty()) EmptyState("Домашніх завдань не знайдено.")
        else upcoming.take(3).forEach { item ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .clickable { onOpenTab(3) }.padding(14.dp),
                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Box(Modifier.size(38.dp).background(Color(0xFFFFF0E5), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center) { Text("✏️") }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.subject.ifBlank { "Інший предмет" }, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(item.text, maxLines = 2, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    formatHomeworkDateParts(item.date)?.let { (date, weekday) ->
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(date, style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE18A4C), fontWeight = FontWeight.Bold)
                            Text(weekday, style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE18A4C))
                        }
                    } ?: item.date.takeIf { it.isNotBlank() }?.let { date ->
                        Text(date, style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE18A4C), fontWeight = FontWeight.Bold)
                    }
                }
                Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
private fun TimetableContent(
    timetable: LibrusTimetableWeek?, homework: List<LibrusHomework>, loading: Boolean, status: String?,
    weekStart: String, currentWeekStart: String, onWeekChange: (String) -> Unit,
    timetableUpdatedAt: Long?, onRefreshTimetableWeek: () -> Unit,
    activeAccountId: String?,
    onLoadAdditionalLessons: suspend (String) -> List<AdditionalLesson>,
    onSaveAdditionalLessons: suspend (String, List<AdditionalLesson>) -> Unit
) {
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
                additionalLessonsMessage = "Не вдалося завантажити додаткові заняття."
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
                additionalLessonsMessage = "Не вдалося зберегти додаткове заняття."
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
                ) { Text("Поточний тиждень", style = MaterialTheme.typography.labelSmall) }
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
                    timetableUpdatedAt?.let { "Останнє оновлення: ${formatFreshness(it)}" } ?: "Ще не оновлювалося",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = onRefreshTimetableWeek, enabled = !loading && activeAccountId != null) {
                Text(if (timetable == null) "Завантажити тиждень" else "Оновити тиждень")
            }
        }
        if (loading) Text("Завантаження розкладу…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }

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
                    Text(
                        "${dayLabels[weekDates.indexOf(selectedDay)]} · ${selectedDay.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    HorizontalDivider()
                    if (selectedLessons.isEmpty()) {
                        Text(
                            "Шкільних уроків немає.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    selectedLessons.forEachIndexed { lessonIndex, lesson ->
                        if (lessonIndex > 0) HorizontalDivider()
                        val linkedHomework = homeworkForLesson(homework, lesson.date, lesson.subject)
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selectedLesson = lesson
                            }.padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(Modifier.weight(0.27f)) {
                                Text(lesson.number?.toString() ?: "—", fontWeight = FontWeight.Bold)
                                val time = listOf(lesson.start, lesson.end).filter { it.isNotBlank() }.joinToString("–")
                                if (time.isNotBlank()) Text(
                                    time,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(Modifier.weight(0.65f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(lesson.subject, fontWeight = FontWeight.Medium)
                                val details = listOf(
                                    lesson.room.takeIf { it.isNotBlank() }?.let { "Каб. $it" },
                                    lesson.teacher
                                ).filterNotNull().joinToString(" · ")
                                if (details.isNotBlank()) Text(
                                    details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (lesson.cancelled) Text(
                                    "Скасовано",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                if (lesson.substitution) Text(
                                    "Заміна · натисніть для деталей",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                lesson.substitutionNote?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (linkedHomework.isNotEmpty()) {
                                Column(
                                    modifier = Modifier.semantics {
                                        contentDescription = linkedHomework.map {
                                            if (it.kind == "exam") "Контрольна робота" else "Домашнє завдання"
                                        }.distinct().joinToString(", ")
                                    },
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (linkedHomework.any { it.kind == "homework" }) Text("✏️")
                                    if (linkedHomework.any { it.kind == "exam" }) Text("📝")
                                }
                            }
                        }
                    }

                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Додаткові заняття", fontWeight = FontWeight.SemiBold)
                        TextButton(enabled = activeAccountId != null && !additionalLessonsLoading && !additionalLessonsSaving,
                            onClick = { openAdditionalLessonEditor(null) }) { Text("Додати заняття") }
                    }
                    additionalLessonsMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (additionalLessonsLoading) {
                        Text("Завантаження…", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val dayAdditionalLessons = additionalLessonsForWeekday(additionalLessons, selectedDay.dayOfWeek.value)
                        if (dayAdditionalLessons.isEmpty()) {
                            Text("На цей день додаткових занять немає.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        dayAdditionalLessons.forEach { lesson ->
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(lesson.title, fontWeight = FontWeight.Medium)
                                    Text("Учитель: ${lesson.teacher}", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Місце: ${lesson.place}", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column {
                                    TextButton(enabled = !additionalLessonsSaving,
                                        onClick = { openAdditionalLessonEditor(lesson) }) { Text("Змінити") }
                                    TextButton(enabled = !additionalLessonsSaving,
                                        onClick = { persistAdditionalLessons(additionalLessons.filterNot { it.id == lesson.id }) }) {
                                        Text("Видалити")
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
            title = { Text(if (editingAdditionalLessonId == null) "Додати заняття" else "Редагувати заняття") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("День тижня", style = MaterialTheme.typography.labelMedium)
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
                        label = { Text("Назва заняття") }, singleLine = true, enabled = !additionalLessonsSaving)
                    OutlinedTextField(value = additionalLessonTeacher,
                        onValueChange = { additionalLessonTeacher = it; additionalLessonFormError = null },
                        label = { Text("Учитель") }, singleLine = true, enabled = !additionalLessonsSaving)
                    OutlinedTextField(value = additionalLessonPlace,
                        onValueChange = { additionalLessonPlace = it; additionalLessonFormError = null },
                        label = { Text("Місце проведення") }, singleLine = true, enabled = !additionalLessonsSaving)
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
                    }) { Text("Зберегти") }
            },
            dismissButton = {
                TextButton(enabled = !additionalLessonsSaving,
                    onClick = { showAdditionalLessonDialog = false }) { Text("Скасувати") }
            }
        )
    }
    selectedLesson?.let { lesson ->
        val linkedHomework = homeworkForLesson(homework, lesson.date, lesson.subject)
        AlertDialog(
            onDismissRequest = { selectedLesson = null },
            title = { Text("Деталі уроку") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        listOf(lesson.number?.let { "Урок №$it" }, formatDay(lesson.date),
                            listOf(lesson.start, lesson.end).filter { it.isNotBlank() }.joinToString("–").takeIf { it.isNotBlank() })
                            .filterNotNull().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Предмет: ${lesson.subject}")
                    Text("Учитель: ${lesson.teacher.ifBlank { "Не вказано" }}")
                    Text("Кабінет: ${lesson.room.ifBlank { "Не вказано" }}")
                    if (lesson.cancelled) Text("Скасовано", color = MaterialTheme.colorScheme.error)
                    if (lesson.substitution) {
                        HorizontalDivider()
                        Text("БУЛО", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Предмет: ${lesson.originalSubject ?: "Не вказано"}")
                        Text("Учитель: ${lesson.originalTeacher ?: "Не вказано"}")
                        Text("Кабінет: ${lesson.originalRoom ?: "Не вказано"}")
                        Text("СТАЛО", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                        lesson.substitutionNote?.takeIf { it.isNotBlank() }?.let { Text("Примітка: $it") }
                    }
                    if (linkedHomework.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Завдання до цього уроку", fontWeight = FontWeight.SemiBold)
                        linkedHomework.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider()
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (item.kind == "exam") "📝" else "✏️")
                                Text(if (item.kind == "exam") "Контрольна робота" else "Домашнє завдання",
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                            Text(item.text, style = MaterialTheme.typography.bodyMedium)
                            if (item.kind == "exam" && (item.category.isNotBlank() || item.time.isNotBlank())) {
                                Text(listOf(item.category, item.time).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            item.teacher.takeIf { it.isNotBlank() }?.let {
                                Text("Учитель: $it", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedLesson = null }) { Text("Закрити") } }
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
private fun GradesContent(grades: List<LibrusGrade>, loading: Boolean, status: String?) {
    var onlyCurrentWorkWeek by remember { mutableStateOf(false) }
    var selectedGrade by remember { mutableStateOf<LibrusGrade?>(null) }
    val today = LocalDate.now()
    val workWeek = currentWorkWeekRange(today)
    val visibleGrades = if (onlyCurrentWorkWeek) filterGradesAddedInCurrentWorkWeek(grades, today) else grades
    val subjectRows = visibleGrades.groupBy { it.subject.ifBlank { "Інший предмет" } }.toSortedMap()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading("Оцінки за предметами")
        FilterChip(
            selected = onlyCurrentWorkWeek,
            onClick = { onlyCurrentWorkWeek = !onlyCurrentWorkWeek },
            label = { Text("Додані цього тижня") }
        )
        if (onlyCurrentWorkWeek) {
            Text(
                "Період: ${workWeek.start.format(DateTimeFormatter.ofPattern("dd.MM"))} – ${workWeek.end.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (loading) Text("Завантаження оцінок…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }
        if (!loading && visibleGrades.isEmpty() && status.isNullOrBlank()) {
            EmptyState(if (onlyCurrentWorkWeek) "Цього навчального тижня оцінок не додано." else "Оцінок не знайдено.")
        }
        if (subjectRows.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.width(124.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                .padding(horizontal = 8.dp, vertical = 10.dp)
                        ) {
                            Text("Предмет", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            Modifier.weight(1f).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                .padding(horizontal = 8.dp, vertical = 10.dp)
                        ) {
                            Text(
                                "Оцінки · від старих до нових",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    subjectRows.entries.forEach { (subject, items) ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.width(124.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .padding(horizontal = 8.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    subject,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(0.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                sortGradesOldestFirst(items).forEach { grade ->
                                    val (gradeBackground, gradeForeground) = gradeColors(grade)
                                    Box(
                                        Modifier.width(48.dp)
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            .background(gradeBackground)
                                            .clickable { selectedGrade = grade }
                                            .padding(horizontal = 4.dp, vertical = 12.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            formatGradeValue(grade.value).ifBlank { "—" },
                                            color = gradeForeground,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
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
                    Text(grade.subject.ifBlank { "Оцінка" }, modifier = Modifier.weight(1f))
                    val (gradeBackground, gradeForeground) = gradeColors(grade)
                    Box(
                        Modifier.background(gradeBackground, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(formatGradeValue(grade.value).ifBlank { "—" }, color = gradeForeground, fontWeight = FontWeight.Bold)
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Дата: ${grade.date.ifBlank { "Не вказано" }}")
                    Text("Тип: ${grade.category.ifBlank { grade.sourceType }}")
                    if (grade.semester.isNotBlank()) Text("Семестр: ${grade.semester}")
                    Text("Автор / учитель: ${grade.teacher.ifBlank { "Не вказано" }}")
                    if (grade.comment.isNotBlank()) Text("Коментар: ${grade.comment}")
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedGrade = null }) { Text("Закрити") }
            }
        )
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
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = selectedKind == "homework",
            onClick = { onSelected("homework") },
            label = { Text(pluralStringResource(R.plurals.homework_count, items.count { it.kind == "homework" }, items.count { it.kind == "homework" }), maxLines = 1) }
        )
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = selectedKind == "exam",
            onClick = { onSelected("exam") },
            label = { Text(pluralStringResource(R.plurals.exam_count, items.count { it.kind == "exam" }, items.count { it.kind == "exam" }), maxLines = 1) }
        )
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = selectedKind == "announcements",
            onClick = { onSelected("announcements") },
            label = {
                val label = stringResource(R.string.school_notices)
                Text(if (announcementsCount > 0) "${label} · $announcementsCount" else label, maxLines = 1)
            }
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
        nearestFirst = selectedKind == "exam" && examsNearestFirst
    )
    val title = if (selectedKind == "homework") "Домашні завдання" else "Контрольні"
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading("Домашні та контрольні")
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selectedKind == "exam") {
            OutlinedButton(
                onClick = { examsNearestFirst = !examsNearestFirst },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (examsNearestFirst) "Сортування: найближчі першими" else "Сортування: найдальші першими")
            }
        }
        if (loading) Text("Завантаження…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }
        if (!loading && selectedItems.isEmpty() && status.isNullOrBlank()) {
            EmptyState(if (selectedKind == "homework") "Домашніх завдань не знайдено." else "Контрольних не знайдено.")
        }
        sections.currentAndFuture.forEach { item -> HomeworkItemCard(item) }
        if (sections.past.isNotEmpty()) {
            TextButton(onClick = { showPast = !showPast }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showPast) "Згорнути минулі (${sections.past.size})"
                    else "Показати минулі (${sections.past.size})")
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
        SectionHeading(stringResource(R.string.school_notices))
        Text(
            stringResource(R.string.announcements_read_only_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (loading) Text(stringResource(R.string.announcements_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }
        if (!loading && notices.isEmpty() && status.isNullOrBlank()) {
            EmptyState(stringResource(R.string.announcements_empty))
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
                    Text(item.subject.ifBlank { "Інший предмет" }, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.fillMaxWidth())
                    Text(if (item.kind == "exam") "Контрольна робота" else "Домашнє завдання",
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
            if (item.teacher.isNotBlank()) Text("Учитель: ${item.teacher}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun EmptyState(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun SyncDiagnosticsCard(items: List<SyncDiagnostic>) {
    var expanded by remember(items) { mutableStateOf(false) }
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
                    Text(stringResource(R.string.sync_problems), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    Text(
                        pluralStringResource(R.plurals.sync_problem_count, items.size, items.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(if (expanded) stringResource(R.string.collapse) else stringResource(R.string.details_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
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
            }
        }
    }
}


internal fun localizedWeekdayLabel(day: DayOfWeek, locale: Locale): String =
    day.getDisplayName(TextStyle.SHORT, locale).uppercase(locale).replace(".", "")


internal fun additionalLessonsForWeekday(lessons: List<AdditionalLesson>, weekday: Int): List<AdditionalLesson> =
    lessons.filter { it.weekday == weekday }.sortedBy { it.title.lowercase(Locale.ROOT) }
