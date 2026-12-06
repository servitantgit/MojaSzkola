package pl.mojaszkola.app.protocol

import androidx.compose.runtime.Composable

/**
 * Debug-only screen: shows the LibrusMailbox ring buffer with Copy / Share actions.
 * The real implementation lives in src/debug; this stub keeps main source set compilable
 * without including any debug-only UI code in release builds.
 */
@Composable
fun MailboxDiagnosticsScreen() {
    // Intentionally empty: debug-only UI is provided by src/debug source set.
}