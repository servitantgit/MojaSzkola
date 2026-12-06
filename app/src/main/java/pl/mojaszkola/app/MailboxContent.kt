package pl.mojaszkola.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pl.mojaszkola.app.protocol.LibrusMessageDetail
import pl.mojaszkola.app.protocol.LibrusMessageSummary
import pl.mojaszkola.app.protocol.LibrusMessagesDetailResult
import pl.mojaszkola.app.protocol.LibrusMessagesInboxResult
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
    onLoadDetail: suspend (String, String, Boolean) -> LibrusMessagesDetailResult
) {
    var sent by remember(accountId) { mutableStateOf(false) }
    var messages by remember(accountId, sent) { mutableStateOf<List<LibrusMessageSummary>>(emptyList()) }
    var loading by remember(accountId, sent) { mutableStateOf(false) }
    var status by remember(accountId, sent) { mutableStateOf<String?>(null) }
    var selected by remember(accountId) { mutableStateOf<LibrusMessageSummary?>(null) }
    var detail by remember(accountId) { mutableStateOf<LibrusMessageDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailStatus by remember { mutableStateOf<String?>(null) }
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
                    status = "Librus odrzucił dostęp do wiadomości. Wymagane może być ponowne logowanie."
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

    LaunchedEffect(accountId, sent) { loadMessages() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            Text(if (sent) "Wysłane wiadomości" else "Odebrane wiadomości",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (loading) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            }
            status?.let {
                Card(Modifier.fillMaxWidth()) {
                    Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold,
                                maxLines = 1)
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
}

private fun formatMailboxDate(value: String): String {
    if (value.isBlank()) return ""
    val parsed = runCatching { OffsetDateTime.parse(value).toLocalDateTime() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(value) }.getOrNull()
        ?: runCatching { Instant.parse(value).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
    return parsed?.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())) ?: value
}
