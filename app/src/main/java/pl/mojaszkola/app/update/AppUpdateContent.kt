package pl.mojaszkola.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun AppUpdateContent(
    currentVersion: String,
    checkResult: AppUpdateCheckResult?,
    downloadState: AppUpdateDownloadState?,
    checking: Boolean,
    startingDownload: Boolean,
    installMessage: String?,
    onCheck: () -> Unit,
    onDownload: (AppUpdateRelease) -> Unit,
    onInstall: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Оновлення застосунку", style = MaterialTheme.typography.titleLarge)
            Text("Встановлена версія: $currentVersion", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onCheck, enabled = !checking) {
                Text(if (checking) "Перевірка…" else "Перевірити оновлення")
            }
            when (val result = checkResult) {
                is AppUpdateCheckResult.Available -> {
                    Text("Доступна версія ${result.release.version}", style = MaterialTheme.typography.titleMedium)
                    Text(result.release.name, style = MaterialTheme.typography.bodySmall)
                    if (result.release.apkSize > 0) {
                        val megabytes = result.release.apkSize / (1024.0 * 1024.0)
                        Text("APK: %.1f МБ".format(java.util.Locale.ROOT, megabytes), style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { onDownload(result.release) },
                        enabled = !startingDownload && downloadState !is AppUpdateDownloadState.Downloading
                    ) {
                        Text(if (startingDownload) "Початок завантаження…" else "Оновити зараз")
                    }
                }
                AppUpdateCheckResult.UpToDate -> Text("Встановлено останню доступну версію.")
                is AppUpdateCheckResult.Failed -> Text(result.message, color = MaterialTheme.colorScheme.error)
                null -> Text("Перевірте GitHub Releases, щоб дізнатися про нову версію.", style = MaterialTheme.typography.bodySmall)
            }
            when (val state = downloadState) {
                is AppUpdateDownloadState.Downloading -> {
                    Text(
                        state.progressPercent?.let { "Завантаження: $it%" } ?: "Завантаження APK…",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (state.progressPercent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(
                        progress = { state.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is AppUpdateDownloadState.Downloaded -> {
                    Text("Версію ${state.version} завантажено. Відкриваємо системне встановлення…")
                    Button(onClick = onInstall) { Text("Відкрити інсталятор") }
                }
                is AppUpdateDownloadState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
                null -> Unit
            }
            installMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Завантаження йде з GitHub Releases. Перед запуском інсталятора перевіряється SHA-256, якщо його надає GitHub. Оновлення встановлюється стандартним засобом Android і не повинно видаляти локальні дані чи сесії.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
