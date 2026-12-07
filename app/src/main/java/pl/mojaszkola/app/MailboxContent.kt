package pl.mojaszkola.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pl.mojaszkola.app.protocol.LibrusMailboxRingBuffer
import pl.mojaszkola.app.protocol.LibrusMessageDetail
import pl.mojaszkola.app.protocol.LibrusMessageReceiver
import pl.mojaszkola.app.protocol.LibrusMessageReceiverGroup
import pl.mojaszkola.app.protocol.LibrusMessageSendRequest
import pl.mojaszkola.app.protocol.LibrusMessageSummary
import pl.mojaszkola.app.protocol.LibrusMessagesDetailResult
import pl.mojaszkola.app.protocol.LibrusMessagesInboxResult
import pl.mojaszkola.app.protocol.LibrusMessagesSendResult
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MailboxContent(
    accountId: String?,
    onLoadInbox: suspend (String) -> LibrusMessagesInboxResult,
    onLoadSent: suspend (String) -> LibrusMessagesInboxResult,
    onLoadDetail: suspend (String, String, Boolean) -> LibrusMessagesDetailResult,
    onLoadReceiverGroups: suspend (String) -> List<LibrusMessageReceiverGroup>,
    onLoadReceivers: suspend (String, String) -> List<LibrusMessageReceiver>,
    onSendMessage: suspend (String, LibrusMessageSendRequest) -> LibrusMessagesSendResult,
    onRunAuthExperiment: suspend (String, String) -> String
) {
    var sent by remember(accountId) { mutableStateOf(false) }
    var messages by remember(accountId, sent) { mutableStateOf<List<LibrusMessageSummary>>(emptyList()) }
    var loading by remember(accountId, sent) { mutableStateOf(false) }
    var status by remember(accountId, sent) { mutableStateOf<String?>(null) }
    var selected by remember(accountId) { mutableStateOf<LibrusMessageSummary?>(null) }
    var detail by remember(accountId) { mutableStateOf<LibrusMessageDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailStatus by remember { mutableStateOf<String?>(null) }
    var composeOpen by remember(accountId) { mutableStateOf(false) }
    var replyTo by remember(accountId) { mutableStateOf<LibrusMessageSummary?>(null) }
    var groups by remember(accountId) { mutableStateOf<List<LibrusMessageReceiverGroup>>(emptyList()) }
    var selectedGroup by remember(accountId) { mutableStateOf<LibrusMessageReceiverGroup?>(null) }
    var receivers by remember(accountId) { mutableStateOf<List<LibrusMessageReceiver>>(emptyList()) }
    var receiver by remember(accountId) { mutableStateOf<LibrusMessageReceiver?>(null) }
    var groupMenu by remember { mutableStateOf(false) }
    var receiverMenu by remember { mutableStateOf(false) }
    var topic by remember(accountId) { mutableStateOf("") }
    var body by remember(accountId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendStatus by remember { mutableStateOf<String?>(null) }
    var diagnosticsText by remember { mutableStateOf<String?>(null) }
    var experimentResults by remember(accountId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var experimentRunning by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    suspend fun loadMessages() {
        val id = accountId
        if (id.isNullOrBlank()) {
            status = "Nie wybrano konta Librus."
            messages = emptyList()
            return
        }
        loading = true
        status = null
        diagnosticsText = null
        LibrusMailboxRingBuffer.clear()
        selected = null
        detail = null
        try {
            when (val result = if (sent) onLoadSent(id) else onLoadInbox(id)) {
                is LibrusMessagesInboxResult.Success -> {
                    messages = result.messages
                    if (messages.isEmpty()) status = if (sent) "Folder wysłanych wiadomości jest pusty." else "Skrzynka odbiorcza jest pusta."
                }
                LibrusMessagesInboxResult.Unauthorized -> {
                    messages = emptyList()
                    status = "Librus odrzucił dostęp do skrzynki pocztowej. Dotknij komunikatu, aby zobaczyć szczegóły i skopiować diagnostykę."
                    val events = LibrusMailboxRingBuffer.dump()
                    diagnosticsText = buildString {
                        appendLine("MojaSzkola: diagnostyka dostępu do skrzynki Librus")
                        appendLine("Liczba zapisanych zdarzeń: ${LibrusMailboxRingBuffer.totalCount()}")
                        appendLine("Wynik: Librus odrzucił dostęp do skrzynki (Unauthorized)")
                        appendLine()
                        if (events.isEmpty()) appendLine("Brak zapisanych zdarzeń.") else events.forEach { appendLine(it) }
                    }
                }
                LibrusMessagesInboxResult.Unavailable -> {
                    messages = emptyList()
                    status = "Nie udało się połączyć z serwerem wiadomości."
                }
                LibrusMessagesInboxResult.InvalidResponse -> {
                    messages = emptyList()
                    status = "Serwer zwrócił nieprawidłową odpowiedź."
                }
            }
        } catch (_: Exception) {
            messages = emptyList()
            status = "Nie udało się pobrać wiadomości."
        } finally {
            loading = false
        }
    }

    fun openCompose(reply: LibrusMessageSummary? = null) {
        replyTo = reply
        receiver = reply?.senderId?.takeIf { it.isNotBlank() }?.let {
            LibrusMessageReceiver(it, reply.sender, "", "")
        }
        topic = if (reply == null) "" else if (reply.subject.startsWith("Re:", true)) reply.subject else "Re: ${reply.subject}"
        body = ""
        sendStatus = null
        composeOpen = true
    }

    LaunchedEffect(accountId, sent) { loadMessages() }
    LaunchedEffect(composeOpen, accountId) {
        if (composeOpen && replyTo == null && accountId != null) {
            groups = runCatching { onLoadReceiverGroups(accountId) }.getOrDefault(emptyList())
            selectedGroup = groups.firstOrNull()
        }
    }
    LaunchedEffect(composeOpen, accountId, selectedGroup?.id) {
        if (composeOpen && replyTo == null && accountId != null && selectedGroup != null) {
            receivers = runCatching { onLoadReceivers(accountId, selectedGroup!!.id) }.getOrDefault(emptyList())
            receiver = null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Тест способів авторизації пошти", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Кожна спроба використовує окрему копію cookies і не змінює основну сесію.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("oauth" to "OAuth", "legacy" to "MultiDomain", "direct" to "Wiadomosci3").forEach { (method, label) ->
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            enabled = experimentRunning == null && accountId != null,
                            onClick = {
                                val id = accountId ?: return@OutlinedButton
                                experimentRunning = method
                                scope.launch {
                                    val result = runCatching { onRunAuthExperiment(id, method) }
                                        .getOrElse { "Помилка тесту: ${it::class.simpleName ?: "Exception"}" }
                                    experimentResults = experimentResults + (method to result)
                                    experimentRunning = null
                                }
                            }
                        ) { Text(if (experimentRunning == method) "…" else label) }
                    }
                }
                experimentResults.forEach { (method, result) ->
                    val label = when (method) {
                        "oauth" -> "OAuth AutoLoginToken"
                        "legacy" -> "Legacy MultiDomainLogon"
                        else -> "Direct Wiadomosci3"
                    }
                    Text(label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Text(result, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clip.setPrimaryClip(ClipData.newPlainText("mail-auth-$method", result))
                        Toast.makeText(context, "Результат скопійовано", Toast.LENGTH_SHORT).show()
                    }) { Text("Скопіювати результат") }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !sent, onClick = {
                if (sent) { sent = false; selected = null; detail = null }
            }, label = { Text("Odebrane") })
            FilterChip(selected = sent, onClick = {
                if (!sent) { sent = true; selected = null; detail = null }
            }, label = { Text("Wysłane") })
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { if (!loading) scope.launch { loadMessages() } }, enabled = !loading) {
                Text("Odśwież")
            }
        }

        if (selected == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (sent) "Wysłane wiadomości" else "Odebrane wiadomości",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Button(onClick = { openCompose() }) { Text("Nowa") }
            }
            if (loading) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            }
            status?.let { message ->
                val canOpenDiagnostics = message.startsWith("Librus odrzucił dostęp do skrzynki pocztowej")
                Card(Modifier.fillMaxWidth().then(
                    if (canOpenDiagnostics) Modifier.clickable { diagnosticsText = diagnosticsText ?: "Журнал діагностики порожній." }
                    else Modifier
                )) {
                    Text(
                        message,
                        Modifier.padding(16.dp),
                        color = if (canOpenDiagnostics) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            messages.forEach { message ->
                Card(Modifier.fillMaxWidth().clickable(enabled = !loading && !detailLoading) {
                    selected = message
                    detail = null
                    detailStatus = null
                    detailLoading = true
                    scope.launch {
                        try {
                            when (val result = onLoadDetail(accountId.orEmpty(), message.id, sent)) {
                                is LibrusMessagesDetailResult.Success -> detail = result.detail
                                LibrusMessagesDetailResult.Unauthorized -> detailStatus = "Librus odrzucił dostęp do treści wiadomości."
                                LibrusMessagesDetailResult.Unavailable -> detailStatus = "Nie udało się pobrać treści wiadomości."
                                LibrusMessagesDetailResult.InvalidResponse -> detailStatus = "Treść wiadomości ma nieprawidłowy format."
                            }
                        } catch (_: Exception) {
                            detailStatus = "Nie udało się otworzyć wiadomości."
                        } finally {
                            detailLoading = false
                        }
                    }
                }) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(message.sender, style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold, maxLines = 1)
                            if (!message.isRead && !sent) Text("Nowa", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall)
                        }
                        Text(message.subject, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatMailboxDate(message.sentAt), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (message.hasAttachments) Text("📎", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            val current = selected!!
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(onClick = { selected = null; detail = null; detailStatus = null }) { Text("Wróć") }
                if (!sent) TextButton(onClick = { openCompose(current) }) { Text("Odpowiedz") }
                if (detailLoading) CircularProgressIndicator()
            }
            Text(current.subject, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Od: ${current.sender}", style = MaterialTheme.typography.bodyMedium)
            Text(formatMailboxDate(current.sentAt), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(Modifier.fillMaxWidth()) {
                Text(detail?.body?.ifBlank { "Treść wiadomości nie jest dostępna." }
                    ?: if (detailLoading) "Ładowanie treści…" else "Treść wiadomości niedostępna.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
            detailStatus?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }

    diagnosticsText?.let { text ->
        AlertDialog(
            onDismissRequest = { diagnosticsText = null },
            title = { Text("Diagnostyka dostępu do poczty") },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("mojaszkola-mailbox-diagnostics", text))
                    Toast.makeText(context, "Diagnostyka skopiowana", Toast.LENGTH_SHORT).show()
                }) { Text("Kopiuj") }
            },
            dismissButton = { TextButton(onClick = { diagnosticsText = null }) { Text("Zamknij") } }
        )
    }

    if (composeOpen) {
        AlertDialog(
            onDismissRequest = { if (!sending) composeOpen = false },
            title = { Text(if (replyTo == null) "Nowa wiadomość" else "Odpowiedz") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (replyTo == null) {
                        Column {
                            OutlinedButton(onClick = { groupMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(selectedGroup?.label ?: "Wybierz grupę adresatów")
                            }
                            DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                                groups.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.label) }, onClick = {
                                        selectedGroup = item
                                        groupMenu = false
                                    })
                                }
                            }
                        }
                        Column {
                            OutlinedButton(onClick = { receiverMenu = true }, modifier = Modifier.fillMaxWidth(),
                                enabled = receivers.isNotEmpty()) {
                                Text(receiver?.name ?: "Wybierz adresata")
                            }
                            DropdownMenu(expanded = receiverMenu, onDismissRequest = { receiverMenu = false }) {
                                receivers.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.name) }, onClick = {
                                        receiver = item
                                        receiverMenu = false
                                    })
                                }
                            }
                        }
                    } else {
                        Text("Do: ${receiver?.name ?: replyTo?.sender ?: "nadawca wiadomości"}")
                    }
                    OutlinedTextField(value = topic, onValueChange = { topic = it }, label = { Text("Temat") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Treść") }, minLines = 4)
                    sendStatus?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (sending) CircularProgressIndicator()
                }
            },
            confirmButton = {
                TextButton(enabled = !sending && topic.isNotBlank() && body.isNotBlank() &&
                    (replyTo != null || receiver != null), onClick = {
                    val id = accountId ?: return@TextButton
                    sending = true
                    sendStatus = null
                    scope.launch {
                        try {
                            val request = LibrusMessageSendRequest(
                                receiverId = receiver?.id.orEmpty(),
                                receiverTypeId = receiver?.typeId ?: selectedGroup?.id.orEmpty(),
                                topic = topic,
                                body = body,
                                replyToId = replyTo?.id
                            )
                            when (val result = onSendMessage(id, request)) {
                                LibrusMessagesSendResult.Sent -> {
                                    composeOpen = false
                                    selected = null
                                    sent = true
                                    loadMessages()
                                }
                                is LibrusMessagesSendResult.Rejected -> sendStatus = result.reason
                                LibrusMessagesSendResult.Unauthorized -> sendStatus = "Librus odrzucił wysłanie wiadomości."
                                LibrusMessagesSendResult.Unavailable -> sendStatus = "Nie udało się połączyć z Librus."
                            }
                        } catch (_: Exception) {
                            sendStatus = "Nie udało się wysłać wiadomości."
                        } finally {
                            sending = false
                        }
                    }
                }) { Text("Wyślij") }
            },
            dismissButton = { TextButton(enabled = !sending, onClick = { composeOpen = false }) { Text("Anuluj") } }
        )
    }
}

private fun formatMailboxDate(value: String): String {
    if (value.isBlank()) return ""
    val parsed = runCatching { OffsetDateTime.parse(value).toLocalDateTime() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(value) }.getOrNull()
        ?: runCatching { Instant.parse(value).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
    return parsed?.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())) ?: value
}
