package pl.mojaszkola.app.protocol

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import pl.mojaszkola.app.BuildConfig

/**
 * Mailbox diagnostics screen. The entry point is shared by source sets to avoid
 * duplicate declarations; the screen is intentionally visible only in debug builds.
 */
@Composable
fun MailboxDiagnosticsScreen() {
    if (!BuildConfig.DEBUG) {
        Text("Діагностика доступна лише у debug-збірці.")
        return
    }

    val context = LocalContext.current
    val lines = LibrusMailboxRingBuffer.dump()
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Діагностика пошти (${LibrusMailboxRingBuffer.totalCount()} подій)",
            style = MaterialTheme.typography.titleMedium
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(lines) { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
        }
        TextButton(onClick = {
            val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clip.setPrimaryClip(
                android.content.ClipData.newPlainText("mailbox-diagnostics", lines.joinToString("\\n"))
            )
            Toast.makeText(context, "Скопійовано в буфер обміну", Toast.LENGTH_SHORT).show()
        }) {
            Text("Скопіювати")
        }
        TextButton(onClick = {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, lines.joinToString("\\n"))
            }
            context.startActivity(Intent.createChooser(sendIntent, "Поділитися діагностикою"))
        }) {
            Text("Поділитися")
        }
    }
}
