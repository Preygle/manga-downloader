package com.preygle.mangabinder.ui

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.data.Availability
import com.preygle.mangabinder.data.Chapter
import com.preygle.mangabinder.data.ChapterList
import com.preygle.mangabinder.data.Manga
import com.preygle.mangabinder.data.db.ChapterDownload
import com.preygle.mangabinder.data.db.DownloadState
import com.preygle.mangabinder.data.db.ReadingProgress
import com.preygle.mangabinder.data.groupByVolume
import com.preygle.mangabinder.data.officialSite
import com.preygle.mangabinder.data.volumeLabel
import com.preygle.mangabinder.export.ExportFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DetailsViewModel(private val c: AppContainer, val mangaId: String) : ViewModel() {
    private val _manga = MutableStateFlow<UiState<Manga>>(UiState.Loading)
    val manga = _manga.asStateFlow()
    private val _chapters = MutableStateFlow<UiState<ChapterList>>(UiState.Loading)
    val chapters = _chapters.asStateFlow()

    val downloads = c.db.downloads().observeForManga(mangaId).map { list -> list.associateBy { it.chapterId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val progress = c.db.progress().observeForManga(mangaId).map { list -> list.associateBy { it.chapterId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val favorite = c.db.library().observe(mangaId).map { it?.favorite == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init { load() }

    fun load() {
        _manga.value = UiState.Loading
        _chapters.value = UiState.Loading
        viewModelScope.launch {
            runCatching { c.api.manga(mangaId) }
                .onSuccess { _manga.value = UiState.Ready(it); c.library.remember(it) }
                .onFailure { e ->
                    // Offline: fall back to what the library saved about it
                    val saved = c.db.library().get(mangaId)
                    _manga.value = if (saved != null) UiState.Ready(
                        Manga(saved.mangaId, saved.title, saved.coverUrl, authors = listOf(saved.authors).filter { it.isNotEmpty() })
                    ) else UiState.Error(e.userMessage())
                }
        }
        viewModelScope.launch {
            val language = c.settings.settings.first().language
            runCatching { c.api.chapters(mangaId, language) }
                .onSuccess { _chapters.value = UiState.Ready(it) }
                .onFailure { e ->
                    val offline = c.db.downloads().done(mangaId).map {
                        Chapter(it.chapterId, mangaId, it.volume, it.number, it.title, it.pagesTotal, null, null)
                    }
                    _chapters.value = if (offline.isNotEmpty()) UiState.Ready(ChapterList(com.preygle.mangabinder.data.dedupeChapters(offline)))
                    else UiState.Error(e.userMessage())
                }
        }
    }

    fun toggleFavorite() = withManga { c.library.remember(it, favorite = !favorite.value) }

    fun download(chapters: List<Chapter>) = withManga { manga ->
        c.library.enqueue(manga, chapters.filter { downloads.value[it.id] == null })
    }

    fun deleteDownloads(chapters: List<Chapter>) = viewModelScope.launch {
        chapters.mapNotNull { downloads.value[it.id] }.forEach { c.library.delete(it) }
    }

    fun retry() = viewModelScope.launch { c.library.retryFailed() }

    suspend fun export(uri: android.net.Uri, title: String, chapters: List<Chapter>, format: ExportFormat) {
        c.exporter.export(uri, title, chapters.mapNotNull { downloads.value[it.id] }, format)
    }

    private fun withManga(block: suspend (Manga) -> Unit) = viewModelScope.launch {
        (manga.value as? UiState.Ready)?.data?.let { block(it) }
    }
}

/** What the user asked to export, kept while the system file picker is open. */
private data class PendingExport(val title: String, val chapters: List<Chapter>, val format: ExportFormat)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(
    container: AppContainer,
    mangaId: String,
    onRead: (chapterId: String) -> Unit,
    onGenre: (genreId: String) -> Unit,
    onBack: () -> Unit,
) {
    val vm = viewModel(key = mangaId) { DetailsViewModel(container, mangaId) }
    val manga by vm.manga.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val favorite by vm.favorite.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var pending by remember { mutableStateOf<PendingExport?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    fun runExport(uri: android.net.Uri?) {
        val job = pending ?: return
        pending = null
        if (uri == null) return
        scope.launch {
            Toast.makeText(context, "Exporting ${job.title}…", Toast.LENGTH_SHORT).show()
            runCatching { vm.export(uri, job.title, job.chapters, job.format) }
                .onSuccess { Toast.makeText(context, "Saved ${job.title}", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.PDF.mimeType), ::runExport,
    )
    val cbzPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.CBZ.mimeType), ::runExport,
    )
    fun export(title: String, list: List<Chapter>, format: ExportFormat) {
        pending = PendingExport(title, list, format)
        val name = title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + "." + format.extension
        if (format == ExportFormat.PDF) pdfPicker.launch(name) else cbzPicker.launch(name)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (manga is UiState.Ready) {
                        IconButton(onClick = vm::toggleFavorite) {
                            Icon(
                                if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                if (favorite) "Remove from library" else "Add to library",
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        when (val m = manga) {
            UiState.Loading -> Loading(Modifier.padding(padding))
            is UiState.Error -> ErrorMessage(m.message, vm::load, Modifier.padding(padding))
            is UiState.Ready -> {
                val chapterList = (chapters as? UiState.Ready)?.data?.readable.orEmpty()
                val resume = remember(chapterList, progress) { resumeTarget(chapterList, progress) }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                    item { Header(m.data) }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { resume?.let { onRead(it.first.id) } },
                                enabled = resume != null,
                                modifier = Modifier.weight(1f),
                            ) { Text(resume?.second ?: "Read") }
                            OutlinedButton(
                                onClick = { confirmAll = true },
                                enabled = chapterList.any { downloads[it.id] == null },
                            ) {
                                Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download all")
                            }
                        }
                    }
                    item { About(m.data) { name -> container.genres.byName(name)?.let { onGenre(it.id) } } }
                    when (val ch = chapters) {
                        UiState.Loading -> item { Loading(Modifier.height(160.dp)) }
                        is UiState.Error -> item { ErrorMessage(ch.message, vm::load, Modifier.height(220.dp)) }
                        is UiState.Ready -> {
                            val list = ch.data.upTo(m.data.lastChapter)
                            if (list.missing != null || list.readable.isEmpty()) item {
                                MissingChapters(
                                    list.missing ?: Availability(0, 0, 0), list.removed,
                                    onOfficial = m.data.officialUrl?.let { { uriHandler.openUri(it) } },
                                    onMangaDex = { uriHandler.openUri("https://mangadex.org/title/$mangaId") },
                                )
                            }
                            groupByVolume(list.all).forEach { (volume, everything) ->
                                val readable = everything.filter { it.officialUrl == null }
                                if (readable.isNotEmpty()) item(key = "vol-$volume") {
                                    VolumeHeader(
                                        label = volumeLabel(volume),
                                        chapters = readable,
                                        downloads = downloads,
                                        onDownload = { vm.download(readable) },
                                        onDelete = { vm.deleteDownloads(readable) },
                                        onExport = { format ->
                                            export("${m.data.title} - ${volumeLabel(volume)}", readable, format)
                                        },
                                    )
                                }
                                items(everything, key = { it.id }) { chapter ->
                                    list.gaps[chapter.id]?.let { GapRow(it) }
                                    val official = chapter.officialUrl
                                    if (official != null) OfficialRow(chapter, official) { uriHandler.openUri(official) }
                                    else ChapterRow(
                                        chapter = chapter,
                                        download = downloads[chapter.id],
                                        progress = progress[chapter.id],
                                        onRead = { onRead(chapter.id) },
                                        onDownload = { vm.download(listOf(chapter)) },
                                        onDelete = { vm.deleteDownloads(listOf(chapter)) },
                                        onRetry = vm::retry,
                                        onExport = { format ->
                                            export("${m.data.title} - ${chapter.label.substringBefore(':')}", listOf(chapter), format)
                                        },
                                    )
                                }
                            }
                            list.gaps[""]?.let { item { GapRow(it) } }
                        }
                    }
                }
                if (confirmAll) {
                    val missing = chapterList.count { downloads[it.id] == null }
                    AlertDialog(
                        onDismissRequest = { confirmAll = false },
                        title = { Text("Download $missing chapters?") },
                        text = { Text("They download in the background, even if you leave the app.") },
                        confirmButton = {
                            TextButton(onClick = { vm.download(chapterList); confirmAll = false }) { Text("Download") }
                        },
                        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
                    )
                }
            }
        }
    }
}

/** Says plainly that chapters are missing, why, and where to read them officially. */
@Composable
private fun MissingChapters(missing: Availability, removed: Int, onOfficial: (() -> Unit)?, onMangaDex: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (missing.have > 0) "${missing.have} of ${missing.total} chapters can be read here" else "No chapters to read here",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                when {
                    removed > 0 -> "MangaDex had to remove $removed chapters at the publisher's request."
                    missing.official > 0 -> "The others are only on the publisher's own sites."
                    else -> "Nobody has shared the others on MangaDex in your language."
                } + if (missing.official > 0) " ${missing.official} open on an official site, where some may need an account or payment." else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOfficial != null) Button(onClick = onOfficial) { Text("Official release") }
                OutlinedButton(onClick = onMangaDex) { Text("Open on MangaDex") }
            }
        }
    }
}

@Composable
private fun GapRow(range: String) {
    Text(
        "$range missing",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** A chapter that opens in the browser, on the publisher's site. */
@Composable
private fun OfficialRow(chapter: Chapter, url: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(chapter.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("On ${officialSite(url)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, "Opens in the browser", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The chapter to open with the main button, and its label. */
private fun resumeTarget(chapters: List<Chapter>, progress: Map<String, ReadingProgress>): Pair<Chapter, String>? {
    if (chapters.isEmpty()) return null
    val last = progress.values.maxByOrNull { it.updatedAt }
    val lastChapter = last?.let { p -> chapters.firstOrNull { it.id == p.chapterId } } ?: return chapters.first() to "Start reading"
    val finished = last.page >= last.pageCount - 1
    val next = if (finished) chapters.getOrNull(chapters.indexOf(lastChapter) + 1) ?: lastChapter else lastChapter
    return next to "Continue ${next.label.substringBefore(':')}"
}

@Composable
private fun Header(manga: Manga) {
    Box(Modifier.fillMaxWidth()) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AsyncImage(
                model = manga.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().blur(24.dp).alpha(0.35f),
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background))
            )
        )
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(manga.coverUrl, manga.title, Modifier.width(120.dp))
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Text(manga.title, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (manga.authors.isNotEmpty()) {
                    Text(
                        manga.authors.joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                val facts = listOfNotNull(
                    manga.status?.replaceFirstChar { it.uppercase() },
                    manga.year?.toString(),
                    manga.contentRating?.takeIf { it != "safe" }?.replaceFirstChar { it.uppercase() },
                )
                if (facts.isNotEmpty()) {
                    Text(
                        facts.joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun About(manga: Manga, onTag: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp).animateContentSize()) {
        if (manga.tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                manga.tags.take(if (expanded) 30 else 6).forEach { AssistChip(onClick = { onTag(it) }, label = { Text(it) }) }
            }
        }
        if (manga.description.isNotBlank()) {
            Text(
                manga.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 8.dp).clickable { expanded = !expanded },
            )
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun VolumeHeader(
    label: String,
    chapters: List<Chapter>,
    downloads: Map<String, ChapterDownload>,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onExport: (ExportFormat) -> Unit,
) {
    val done = chapters.count { downloads[it.id]?.state == DownloadState.DONE }
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(
                "${chapters.size} ${if (chapters.size == 1) "chapter" else "chapters"}" + if (done > 0) " · $done downloaded" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (chapters.any { downloads[it.id] == null }) {
            IconButton(onClick = onDownload) { Icon(Icons.Default.Download, "Download $label") }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "$label options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val complete = done == chapters.size
                DropdownMenuItem(
                    text = { Text(if (complete) "Export as PDF" else "Export as PDF (download first)") },
                    enabled = complete,
                    onClick = { menu = false; onExport(ExportFormat.PDF) },
                )
                DropdownMenuItem(
                    text = { Text(if (complete) "Export as CBZ" else "Export as CBZ (download first)") },
                    enabled = complete,
                    onClick = { menu = false; onExport(ExportFormat.CBZ) },
                )
                DropdownMenuItem(
                    text = { Text("Delete downloads") },
                    enabled = chapters.any { downloads[it.id] != null },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    chapter: Chapter,
    download: ChapterDownload?,
    progress: ReadingProgress?,
    onRead: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onExport: (ExportFormat) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val read = progress != null && progress.page >= progress.pageCount - 1
    Box {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onRead, onLongClick = { menu = true })
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).alpha(if (read) 0.5f else 1f)) {
                Text(chapter.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = listOfNotNull(
                    chapter.group,
                    "${chapter.pages} pages",
                    progress?.takeIf { !read }?.let { "page ${it.page + 1}/${it.pageCount}" },
                ).joinToString(" · ")
                Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                when (download?.state) {
                    null -> IconButton(onClick = onDownload) { Icon(Icons.Default.Download, "Download ${chapter.label}") }
                    DownloadState.QUEUED -> Icon(Icons.Default.HourglassTop, "Queued", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    DownloadState.DOWNLOADING -> CircularProgressIndicator(
                        progress = { if (download.pagesTotal > 0) download.pagesDone / download.pagesTotal.toFloat() else 0f },
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 3.dp,
                    )
                    DownloadState.DONE -> IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.CheckCircle, "Downloaded", tint = MaterialTheme.colorScheme.primary)
                    }
                    DownloadState.FAILED -> IconButton(onClick = onRetry) {
                        Icon(Icons.Default.ErrorOutline, "Failed: ${download.error}. Retry", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (download == null) DropdownMenuItem(text = { Text("Download") }, onClick = { menu = false; onDownload() })
            if (download?.state == DownloadState.DONE) {
                DropdownMenuItem(text = { Text("Export as PDF") }, onClick = { menu = false; onExport(ExportFormat.PDF) })
                DropdownMenuItem(text = { Text("Export as CBZ") }, onClick = { menu = false; onExport(ExportFormat.CBZ) })
            }
            if (download != null) {
                DropdownMenuItem(
                    text = { Text(if (download.state == DownloadState.DONE) "Delete download" else "Cancel download") },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}
