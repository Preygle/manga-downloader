package com.preygle.mangabinder.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.preygle.mangabinder.update.Release
import com.preygle.mangabinder.update.UpdateState
import com.preygle.mangabinder.update.Updater
import kotlinx.coroutines.launch

/** The newer release to offer on Home; null once the user picks "Later" for that version. */
@Composable
fun updateOffer(updater: Updater): Release? {
    val latest by updater.latest.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    val dismissed by updater.dismissed.collectAsStateWithLifecycle()
    return latest?.takeIf { updater.isNewer(it) && (it.version != dismissed || state != UpdateState.Idle) }
}

/** Home-screen card offering a newer release. */
@Composable
fun UpdateBanner(updater: Updater, release: Release, modifier: Modifier = Modifier) {
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.SystemUpdate, null, Modifier.padding(end = 12.dp))
                Text("MangaBinder ${release.version} is available", style = MaterialTheme.typography.titleSmall)
            }
            notesPreview(release)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            UpdateProgress(state)
            if (state !is UpdateState.Downloading && state != UpdateState.Verifying && state != UpdateState.Installing) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = { updater.dismiss(release.version) }) { Text("Later") }
                    Button(onClick = { scope.launch { updater.install(release) } }) {
                        Text(if (state is UpdateState.Failed) "Try again" else "Update")
                    }
                }
            }
        }
    }
}

/** Settings row: current version, and checking for / installing a newer one. */
@Composable
fun UpdateSettingsRow(updater: Updater) {
    val latest by updater.latest.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    val checking by updater.checking.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val release: Release? = latest?.takeIf { updater.isNewer(it) }

    ListItem(
        headlineContent = { Text(if (release != null) "Update to ${release.version}" else "Check for updates") },
        supportingContent = {
            Column {
                Text(
                    when {
                        checking -> "Checking…"
                        release != null -> "You have ${updater.currentVersion}. Tap to download and install."
                        else -> "You have the latest version (${updater.currentVersion})."
                    }
                )
                UpdateProgress(state)
            }
        },
        trailingContent = { if (checking) CircularProgressIndicator(Modifier.padding(4.dp)) },
        modifier = Modifier.clickable(enabled = !checking) {
            scope.launch {
                if (release != null) updater.install(release)
                else updater.check(force = true)
                    .onSuccess { found ->
                        if (!updater.isNewer(found)) Toast.makeText(context, "You're up to date.", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { Toast.makeText(context, "Couldn't check: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        },
    )
}

@Composable
private fun UpdateProgress(state: UpdateState) {
    when (state) {
        is UpdateState.Downloading -> {
            Text("Downloading… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 8.dp))
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        UpdateState.Verifying -> Text("Checking the download…", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 8.dp))
        UpdateState.Installing -> Text("Confirm the update in Android's installer.", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 8.dp))
        is UpdateState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
        UpdateState.Idle -> Unit
    }
}

/** First lines of the release notes as plain text (they're Markdown on GitHub). */
private fun notesPreview(release: Release): String? =
    release.notes.lineSequence()
        .map { it.trim().trimStart('#', '-', '*', ' ').replace("**", "").replace("`", "") }
        .filter { it.isNotEmpty() }
        .take(3)
        .joinToString("\n")
        .ifEmpty { null }
