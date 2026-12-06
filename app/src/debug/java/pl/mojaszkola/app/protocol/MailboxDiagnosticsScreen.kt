package pl.mojaszkola.app.protocol

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ContextMixin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast

/**
 * Debug-only screen: shows the LibrusMailbox ring buffer with Copy / Share actions.
 * Only compiled into debug builds via the src/debug source set.
 */
@Composable
fun MailboxDiagnosticsScreen() {
    val context = LocalContext.current
    val lines = LibrusMailboxRingBuffer.dump()
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(text = "Діагностика пошти (${LibrusMailboxRingBuffer.totalCount()} подій)", style = MaterialTheme.typography.titleMedium)
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(lines) { line ->
                Text(text = line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
        TextButton(
            onClick = {
                val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clip.setPrimaryClip(android.content.ClipData.newPlainText("mailbox-diagnostics", lines.joinToString("\n")))
                Toast.makeText(context, "Скопійовано в буфер обміну", Toast.LENGTH_SHORT).show()
            }
        ) {
            Text(text = "Скопіювати")
        }
        TextButton(
            onClick = {
                val sendIntent = Intent().apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
                }
                context.startActivity(Intent.createChooser(sendIntent, "Поділитися діагностикою"))
            }
        ) {
            Text(text = "Поділитися")
        }
    }
}