package com.preygle.mangabinder.ui

import android.app.Activity
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChromeReaderMode
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.MainActivity
import com.preygle.mangabinder.data.AppSettings
import com.preygle.mangabinder.data.Chapter
import com.preygle.mangabinder.data.ReaderMode
import com.preygle.mangabinder.data.db.DownloadState
import com.preygle.mangabinder.data.db.ReadingProgress
import com.preygle.mangabinder.data.dedupeChapters
import com.preygle.mangabinder.data.missingRange
import com.preygle.mangabinder.data.wholeNumber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A chapter ready to read: its pages (local files or URLs) and where to start. */
data class ReaderChapter(val chapter: Chapter, val pages: List<Any>, val startPage: Int)

class ReaderViewModel(private val c: AppContainer, private val mangaId: String, startChapterId: String) : ViewModel() {
    private var chapters: List<Chapter> = emptyList()
    private val _state = MutableStateFlow<UiState<ReaderChapter>>(UiState.Loading)
    val state = _state.asStateFlow()
    val settings = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private var job: Job? = null

    init { open(startChapterId) }

    val previous: Chapter? get() = neighbour(-1)
    val next: Chapter? get() = neighbour(+1)

    fun open(chapterId: String) {
        job?.cancel()
        _state.value = UiState.Loading
        job = viewModelScope.launch {
            runCatching {
                val dataSaver = c.settings.settings.first().dataSaver
                if (chapters.isEmpty()) chapters = loadChapters()
                val chapter = chapters.firstOrNull { it.id == chapterId } ?: error("Chapter not found")
                val download = c.db.downloads().get(chapterId)
                val local = if (download?.state == DownloadState.DONE) c.library.pageFiles(mangaId, chapterId) else emptyList()
                val pages: List<Any> = local.ifEmpty { c.api.pageUrls(chapterId, dataSaver) }
                val saved = c.db.progress().get(chapterId)
                val start = saved?.takeIf { it.page < it.pageCount - 1 }?.page?.coerceIn(0, pages.lastIndex) ?: 0
                ReaderChapter(chapter, pages, start)
            }.onSuccess { _state.value = UiState.Ready(it) }
                .onFailure { _state.value = UiState.Error(it.userMessage()) }
        }
    }

    fun saveProgress(chapter: Chapter, page: Int, pageCount: Int) = viewModelScope.launch {
        c.db.progress().upsert(ReadingProgress(chapter.id, mangaId, chapter.label, page, pageCount))
    }

    fun setMode(mode: ReaderMode) = viewModelScope.launch { c.settings.update { it.copy(readerMode = mode) } }

    private suspend fun loadChapters(): List<Chapter> {
        val language = c.settings.settings.first().language
        return runCatching { c.api.chapters(mangaId, language).readable }.getOrElse { e ->
            // Offline: read what's downloaded
            c.db.downloads().done(mangaId)
                .map { Chapter(it.chapterId, mangaId, it.volume, it.number, it.title, it.pagesTotal, null, null) }
                .let(::dedupeChapters)
                .ifEmpty { throw e }
        }
    }

    private fun neighbour(step: Int): Chapter? {
        val current = (_state.value as? UiState.Ready)?.data?.chapter ?: return null
        return chapters.getOrNull(chapters.indexOfFirst { it.id == current.id } + step)
    }
}

@Composable
fun ReaderScreen(container: AppContainer, mangaId: String, chapterId: String, onBack: () -> Unit) {
    val vm = viewModel(key = "$mangaId/$chapterId") { ReaderViewModel(container, mangaId, chapterId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(true) }

    // Full screen while reading; the system bars come back with the controls
    val view = LocalView.current
    DisposableEffect(overlay) {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (overlay) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars()) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val s = state) {
            UiState.Loading -> Loading()
            is UiState.Error -> Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                ErrorMessage(s.message, onRetry = { vm.open(chapterId) })
            }
            is UiState.Ready -> key(s.data.chapter.id) {
                ChapterReader(
                    chapter = s.data,
                    mode = settings.readerMode,
                    volumeKeys = settings.volumeKeys,
                    overlay = overlay,
                    onToggleOverlay = { overlay = !overlay },
                    onPageChange = { page -> vm.saveProgress(s.data.chapter, page, s.data.pages.size) },
                    previous = vm.previous,
                    next = vm.next,
                    onOpen = {
                        // Page turns can lead straight into a later chapter: say so when some are missing between
                        gapBetween(s.data.chapter, it)?.let { gap -> Toast.makeText(view.context, "$gap can't be read here", Toast.LENGTH_LONG).show() }
                        vm.open(it.id)
                        overlay = true
                    },
                    onMode = vm::setMode,
                    onBack = onBack,
                )
            }
        }
    }
}

@Composable
private fun ChapterReader(
    chapter: ReaderChapter,
    mode: ReaderMode,
    volumeKeys: Boolean,
    overlay: Boolean,
    onToggleOverlay: () -> Unit,
    onPageChange: (Int) -> Unit,
    previous: Chapter?,
    next: Chapter?,
    onOpen: (Chapter) -> Unit,
    onMode: (ReaderMode) -> Unit,
    onBack: () -> Unit,
) {
    val pages = chapter.pages
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = chapter.startPage)
    val pagerState = rememberPagerState(initialPage = chapter.startPage) { pages.size }
    val vertical = mode == ReaderMode.VERTICAL

    // Current page, saved as progress once the reader settles on it
    val currentPage = if (vertical) {
        if (!listState.canScrollForward && pages.isNotEmpty()) pages.lastIndex
        else listState.firstVisibleItemIndex.coerceAtMost(pages.lastIndex)
    } else pagerState.currentPage
    LaunchedEffect(vertical) {
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        snapshotFlow {
            if (vertical) {
                if (!listState.canScrollForward && pages.isNotEmpty()) pages.lastIndex else listState.firstVisibleItemIndex
            } else pagerState.currentPage
        }.debounce(400).collect { onPageChange(it.coerceIn(0, pages.lastIndex)) }
    }

    // Volume keys: down moves on, up goes back; past the last page, down opens the next chapter
    val activity = LocalView.current.context as MainActivity
    val keys = remember { Channel<Boolean>(Channel.CONFLATED) }
    DisposableEffect(volumeKeys, vertical) {
        val handler = { down: Boolean, held: Boolean ->
            val moving = if (vertical) listState.isScrollInProgress else pagerState.isScrollInProgress
            if (!held || !moving) keys.trySend(down)
            Unit
        }
        if (volumeKeys) activity.onVolumeKey = handler
        onDispose { if (activity.onVolumeKey === handler) activity.onVolumeKey = null }
    }
    val hideOverlay by rememberUpdatedState { if (overlay) onToggleOverlay() }
    val openNext by rememberUpdatedState { next?.let(onOpen); Unit }
    LaunchedEffect(vertical) {
        for (down in keys) {
            hideOverlay()
            val atEnd = if (vertical) !listState.canScrollForward else pagerState.currentPage >= pages.lastIndex
            if (down && atEnd) {
                openNext()
                continue
            }
            try {
                if (vertical) {
                    val step = listState.layoutInfo.viewportSize.height * 0.85f
                    listState.animateScrollBy(if (down) step else -step)
                } else {
                    pagerState.animateScrollToPage((pagerState.currentPage + if (down) 1 else -1).coerceAtLeast(0))
                }
            } catch (e: CancellationException) {
                ensureActive() // a finger took over the scroll: keep listening for keys
            }
        }
    }

    if (vertical) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onToggleOverlay() }) },
        ) {
            itemsIndexed(pages, key = { i, _ -> i }) { _, page -> PageImage(page, fillWidth = true) }
            item { ChapterEnd(next, next?.let { gapBetween(chapter.chapter, it) }, onOpen) }
        }
    } else {
        HorizontalPager(
            state = pagerState,
            reverseLayout = mode == ReaderMode.PAGED_RTL,
            modifier = Modifier.fillMaxSize(),
        ) { index -> ZoomablePage(pages[index], onTap = onToggleOverlay) }
    }

    AnimatedVisibility(overlay, enter = fadeIn(), exit = fadeOut()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.75f)).statusBarsPadding()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(
                    chapter.chapter.label,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.ChromeReaderMode, "Reading mode", tint = Color.White)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ReaderMode.entries.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m.label) },
                                leadingIcon = { RadioButton(selected = m == mode, onClick = null) },
                                onClick = { menu = false; onMode(m) },
                            )
                        }
                    }
                }
            }
            Box(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.75f)).navigationBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { previous?.let(onOpen) }, enabled = previous != null) {
                    Icon(Icons.Default.SkipPrevious, "Previous chapter", tint = if (previous != null) Color.White else Color.Gray)
                }
                var dragging by remember { mutableStateOf(false) }
                var sliderValue by remember { mutableFloatStateOf(0f) }
                Slider(
                    value = if (dragging) sliderValue else currentPage.toFloat(),
                    onValueChange = { dragging = true; sliderValue = it },
                    onValueChangeFinished = {
                        dragging = false
                        val target = sliderValue.toInt()
                        scope.launch { if (vertical) listState.scrollToItem(target) else pagerState.scrollToPage(target) }
                    },
                    valueRange = 0f..(pages.lastIndex.coerceAtLeast(1)).toFloat(),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${(if (dragging) sliderValue.toInt() else currentPage) + 1} / ${pages.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                IconButton(onClick = { next?.let(onOpen) }, enabled = next != null) {
                    Icon(Icons.Default.SkipNext, "Next chapter", tint = if (next != null) Color.White else Color.Gray)
                }
            }
        }
    }
}

@Composable
private fun PageImage(model: Any, fillWidth: Boolean, modifier: Modifier = Modifier) {
    var loaded by remember(model) { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().heightIn(min = if (loaded) 0.dp else 480.dp), contentAlignment = Alignment.Center) {
        if (!loaded) CircularProgressIndicator(color = Color.White)
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = if (fillWidth) ContentScale.FillWidth else ContentScale.Fit,
            onSuccess = { loaded = true },
            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        )
    }
}

/** Pinch or double-tap to zoom; while not zoomed, swipes go to the pager. */
@Composable
private fun ZoomablePage(model: Any, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val maxX = size.width * (scale - 1) / 2
                            val maxY = size.height * (scale - 1) / 2
                            val moved = offset + event.calculatePan()
                            offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                            if (scale == 1f) offset = Offset.Zero
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    ) {
        PageImage(model, fillWidth = false, Modifier.fillMaxSize())
    }
}

/** The chapters missing between one chapter and a later one, or null. */
private fun gapBetween(from: Chapter, to: Chapter): String? {
    return missingRange(from.wholeNumber ?: return null, to.wholeNumber ?: return null)
}

@Composable
private fun ChapterEnd(next: Chapter?, gap: String?, onOpen: (Chapter) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (next != null) {
            Text("Up next: ${next.label}", color = Color.White, style = MaterialTheme.typography.bodyLarge)
            if (gap != null) Text("$gap can't be read here", color = Color.LightGray, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { onOpen(next) }, modifier = Modifier.padding(top = 12.dp)) { Text("Read next chapter") }
        } else {
            Text("You're all caught up", color = Color.White, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
