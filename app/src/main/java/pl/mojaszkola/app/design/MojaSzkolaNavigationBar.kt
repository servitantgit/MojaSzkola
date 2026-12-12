package pl.mojaszkola.app.design

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Text
import pl.mojaszkola.app.R

/**
 * Shared primary navigation. Destination indices remain aligned with the existing
 * dashboard state contract; this component owns presentation only.
 */
@Composable
internal fun MojaSzkolaNavigationBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val tabs = listOf(
        Triple(stringResource(R.string.home), "🏠", 0),
        Triple(stringResource(R.string.timetable), "🗓️", 1),
        Triple(stringResource(R.string.grades), "⭐", 2),
        Triple(stringResource(R.string.tasks), "📚", 3),
        Triple(stringResource(R.string.frekwencja), "📊", 4),
        Triple(stringResource(R.string.home_shortcut_mailbox), "✉️", 5)
    )
    NavigationBar(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        tabs.forEach { (label, icon, index) ->
            NavigationBarItem(
                selected = selectedTab == index,
                onClick = { onTabSelected(index) },
                icon = { Text(icon, style = MaterialTheme.typography.titleMedium) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                alwaysShowLabel = false,
                modifier = Modifier.semantics { contentDescription = label }
            )
        }
    }
}
