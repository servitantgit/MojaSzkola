package pl.mojaszkola.app.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class MojaSzkolaAccountOption(val id: String, val label: String)
internal data class MojaSzkolaLanguageOption(val code: String, val shortLabel: String, val label: String)

/**
 * Presentation-only authenticated app bar. Account and language state remain owned
 * by the caller; this component only renders menus and forwards user selections.
 */
@Composable
internal fun MojaSzkolaTopBar(
    accounts: List<MojaSzkolaAccountOption>,
    selectedAccountId: String?,
    activeAccountLabel: String,
    accountSelectionEnabled: Boolean,
    languageOptions: List<MojaSzkolaLanguageOption>,
    selectedLanguageCode: String,
    onAccountSelected: (String) -> Unit,
    onLanguageSelected: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    val selectedLanguage = languageOptions.firstOrNull { it.code == selectedLanguageCode }
        ?: languageOptions.firstOrNull()

    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (accounts.size > 1) {
                TextButton(onClick = { accountMenuExpanded = true }, enabled = accountSelectionEnabled) {
                    Text(activeAccountLabel + "  ⌄", maxLines = 1)
                }
            } else {
                Text(activeAccountLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            DropdownMenu(expanded = accountMenuExpanded, onDismissRequest = { accountMenuExpanded = false }) {
                accounts.forEach { account ->
                    DropdownMenuItem(
                        text = { Text((if (account.id == selectedAccountId) "✓ " else "") + account.label) },
                        enabled = accountSelectionEnabled,
                        onClick = {
                            accountMenuExpanded = false
                            if (account.id != selectedAccountId) onAccountSelected(account.id)
                        }
                    )
                }
            }
        }
        Box {
            TextButton(onClick = { languageMenuExpanded = true }) {
                Text((selectedLanguage?.shortLabel ?: "") + "  ⌄")
            }
            DropdownMenu(expanded = languageMenuExpanded, onDismissRequest = { languageMenuExpanded = false }) {
                languageOptions.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            languageMenuExpanded = false
                            if (option.code != selectedLanguageCode) onLanguageSelected(option.code)
                        }
                    )
                }
            }
        }
        TextButton(onClick = onOpenSettings) { Text("⚙") }
    }
}
