package com.preygle.mangabinder.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.data.AppSettings
import com.preygle.mangabinder.data.LANGUAGES
import com.preygle.mangabinder.data.ReaderMode
import com.preygle.mangabinder.data.db.DownloadState
import com.preygle.mangabinder.export.label
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(container: AppContainer, onOpenManga: (String) -> Unit) {
    val items by remember { container.db.library().observeLibrary() }.collectAsStateWithLifecycle(null)
    Scaffold(topBar = { TopAppBar(title = { Text("Library") }) }) { padding ->
        val list = items
        when {
            list == null -> Loading(Modifier.padding(padding))
            list.isEmpty() -> EmptyMessage(
                "Your library is empty",
                "Tap the heart on a manga to save it here. Manga you download show up here too.",
                Modifier.padding(padding),
            )
            else -> CoverGrid(
                items = list,
                key = { it.entry.mangaId },
                title = { it.entry.title },
                cover = { it.entry.coverUrl },
                subtitle = { if (it.downloaded > 0) "${it.downloaded} downloaded" else null },
                onClick = { onOpenManga(it.entry.mangaId) },
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(container: AppContainer, onOpenManga: (String) -> Unit) {
    val downloads by remember { container.db.downloads().observeAll() }.collectAsStateWithLifecycle(null)
    val library by remember { container.db.library().observeLibrary() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val titles = library.associate { it.entry.mangaId to it.entry.title }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                actions = {
                    if (downloads.orEmpty().any { it.state == DownloadState.FAILED }) {
                        IconButton(onClick = { scope.launch { container.library.retryFailed() } }) {
                            Icon(Icons.Default.Refresh, "Retry failed downloads")
                        }
                    }
                },
            )
        },
    ) { padding ->
        val list = downloads
        when {
            list == null -> Loading(Modifier.padding(padding))
            list.isEmpty() -> EmptyMessage(
                "No downloads yet",
                "Open a manga and tap the download icon next to a chapter or a volume.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                list.groupBy { it.mangaId }.forEach { (mangaId, chapters) ->
                    item(key = mangaId) {
                        val active = chapters.count { it.state != DownloadState.DONE }
                        ListItem(
                            headlineContent = { Text(titles[mangaId] ?: "Manga", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text("${chapters.count { it.state == DownloadState.DONE }} downloaded" +
                                    if (active > 0) " · $active in queue" else "")
                            },
                            trailingContent = {
                                IconButton(onClick = { scope.launch { container.library.deleteManga(mangaId) } }) {
                                    Icon(Icons.Default.Delete, "Delete all downloads of this manga")
                                }
                            },
                            modifier = Modifier.clickable(onClick = { onOpenManga(mangaId) }),
                        )
                    }
                    items(chapters.filter { it.state != DownloadState.DONE }, key = { it.chapterId }) { d ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(d.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                when (d.state) {
                                    DownloadState.DOWNLOADING -> LinearProgressIndicator(
                                        progress = { if (d.pagesTotal > 0) d.pagesDone / d.pagesTotal.toFloat() else 0f },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    )
                                    DownloadState.FAILED -> Text(
                                        "Failed: ${d.error}",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    else -> Text("Queued", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconButton(onClick = { scope.launch { container.library.delete(d) } }) {
                                Icon(Icons.Default.Close, "Cancel ${d.label}")
                            }
                        }
                    }
                    item { HorizontalDivider() }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer, onAccount: () -> Unit, onBack: () -> Unit) {
    val account by container.sync.state.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val scope = rememberCoroutineScope()
    var storage by remember { mutableLongStateOf(0L) }
    var languagePicker by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { storage = container.library.storageUsed() }
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { container.settings.update(transform) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            if (container.sync.enabled) item {
                ListItem(
                    headlineContent = { Text("Account") },
                    supportingContent = {
                        Text(account.username?.let { "Signed in as $it" } ?: "Sign in to sync your library and progress with your PC")
                    },
                    modifier = Modifier.clickable(onClick = onAccount),
                )
            }
            item { SettingsHeader("Browsing") }
            item {
                ListItem(
                    headlineContent = { Text("Chapter language") },
                    supportingContent = { Text(LANGUAGES.firstOrNull { it.first == settings.language }?.second ?: settings.language) },
                    modifier = Modifier.clickable(onClick = { languagePicker = true }),
                )
            }
            item {
                SwitchRow(
                    "Only list manga with all their chapters",
                    "Publishers have had many popular series removed from MangaDex. Search still finds those, and shows how much is there.",
                    settings.completeOnly,
                ) { on -> update { it.copy(completeOnly = on) } }
            }
            item {
                SwitchRow("Show suggestive content", "Fan service and similar", settings.showSuggestive) { on ->
                    update { it.copy(showSuggestive = on) }
                }
            }
            item {
                SwitchRow("Show mature content (18+)", "Erotica-rated titles. Explicit titles are never shown.", settings.showErotica) { on ->
                    update { it.copy(showErotica = on) }
                }
            }
            item { SettingsHeader("Reading & downloads") }
            ReaderMode.entries.forEach { mode ->
                item {
                    ListItem(
                        headlineContent = { Text(mode.label) },
                        leadingContent = { RadioButton(selected = settings.readerMode == mode, onClick = null) },
                        modifier = Modifier.selectable(settings.readerMode == mode, onClick = { update { it.copy(readerMode = mode) } }),
                    )
                }
            }
            item {
                SwitchRow(
                    "Scroll with the volume keys",
                    "While reading. If music, a video or a call is playing, the keys change the volume as usual.",
                    settings.volumeKeys,
                ) { on -> update { it.copy(volumeKeys = on) } }
            }
            item {
                SwitchRow("Data saver", "Smaller, compressed pages when reading and downloading", settings.dataSaver) { on ->
                    update { it.copy(dataSaver = on) }
                }
            }
            item {
                ListItem(
                    headlineContent = { Text("Storage used by downloads") },
                    supportingContent = { Text(formatBytes(storage)) },
                )
            }
            item { SettingsHeader("About") }
            item { UpdateSettingsRow(container.updater) }
            item {
                ListItem(
                    headlineContent = { Text("MangaBinder ${com.preygle.mangabinder.BuildConfig.VERSION_NAME}") },
                    supportingContent = {
                        Text(
                            "Manga data and images come from MangaDex (mangadex.org). MangaBinder isn't affiliated " +
                                "with MangaDex. Only download what you have the right to, and support the creators " +
                                "by buying official releases.",
                        )
                    },
                )
            }
        }
    }

    if (languagePicker) {
        AlertDialog(
            onDismissRequest = { languagePicker = false },
            title = { Text("Chapter language") },
            text = {
                LazyColumn {
                    items(LANGUAGES) { (code, name) ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(code == settings.language, onClick = {
                                    update { it.copy(language = code) }
                                    languagePicker = false
                                })
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = code == settings.language, onClick = null)
                            Text(name, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { languagePicker = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun SettingsHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(checked, onValueChange = onChange),
    )
}
