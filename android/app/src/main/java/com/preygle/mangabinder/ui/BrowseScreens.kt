package com.preygle.mangabinder.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.data.Filters
import com.preygle.mangabinder.data.ListOrder
import com.preygle.mangabinder.data.Manga
import com.preygle.mangabinder.data.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PagedState(
    val items: List<Manga> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val endReached: Boolean = false,
    /** Manga id to how much of it can be read, for those with chapters missing. */
    val notes: Map<String, String> = emptyMap(),
)

/**
 * Infinite-scrolling manga list living in its owner's scope; `source` fetches one page at an offset.
 * With [filters] asking for complete manga only, the others are left out unless [showAll] (search).
 */
class PagedLoader(
    private val scope: CoroutineScope,
    private val c: AppContainer,
    private val showAll: Boolean = false,
    private val source: suspend (filters: Filters, offset: Int) -> Page<Manga>?,
) {
    private val _state = MutableStateFlow(PagedState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var offset = 0

    fun reset() {
        job?.cancel()
        offset = 0
        _state.value = PagedState()
        loadMore()
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.endReached) return
        _state.update { it.copy(loading = true, error = null) }
        job = scope.launch {
            val filters = c.settings.settings.first().filters
            runCatching {
                val index = c.catalog.index(filters.language)
                var added = 0
                // Leaving some out can empty a whole page: keep going until there's a screenful
                do {
                    val page = source(filters, offset)
                    if (page == null) {
                        _state.value = PagedState(endReached = true)
                        return@runCatching
                    }
                    offset += page.items.size
                    val missing = page.items.associateWith { index?.missing(it) }
                    val shown = if (showAll || !filters.completeOnly) page.items else page.items.filter { missing[it] == null }
                    added += shown.size
                    val end = !page.hasMore || page.items.isEmpty() || offset > MAX_OFFSET
                    _state.update { s ->
                        s.copy(
                            items = (s.items + shown).distinctBy { it.id },
                            notes = s.notes + shown.mapNotNull { m -> missing[m]?.let { m.id to it.label } },
                            loading = !end && added < SCREENFUL,
                            endReached = end,
                        )
                    }
                } while (_state.value.loading)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                _state.update { it.copy(loading = false, error = e.userMessage()) }
            }
        }
    }
}

private const val SCREENFUL = 12
/** MangaDex doesn't list beyond 10,000. */
private const val MAX_OFFSET = 9_900

class SearchViewModel(private val c: AppContainer) : ViewModel() {
    val query = MutableStateFlow("")
    val results = PagedLoader(viewModelScope, c, showAll = true) { filters, offset ->
        val q = query.value.trim()
        if (q.isEmpty()) null else c.api.search(q, filters, offset)
    }

    init {
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            combine(query.map { it.trim() }.debounce(400), c.settings.settings.map { it.filters }) { q, f -> q to f }
                .distinctUntilChanged()
                .collect { results.reset() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(container: AppContainer, onOpenManga: (String) -> Unit) {
    val vm = viewModel { SearchViewModel(container) }
    val query by vm.query.collectAsStateWithLifecycle()
    val state by vm.results.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }

    Scaffold(
        topBar = {
            OutlinedTextField(
                value = query,
                onValueChange = { vm.query.value = it },
                placeholder = { Text("Search manga by name") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) {
                        Icon(Icons.Default.Clear, "Clear")
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .padding(top = 24.dp)
                    .focusRequester(focus),
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PagedResults(
                state = state,
                emptyTitle = if (query.isBlank()) "Find your next read" else "No results",
                emptyBody = if (query.isBlank()) "Type a title to search MangaDex." else
                    "Nothing matches \"$query\" in your language and content settings.",
                onOpenManga = onOpenManga,
                onLoadMore = vm.results::loadMore,
                onRetry = vm.results::loadMore,
            )
        }
    }
}

class BrowseViewModel(c: AppContainer, order: ListOrder) : ViewModel() {
    val results = PagedLoader(viewModelScope, c) { filters, offset -> c.api.list(order, filters, offset, 60) }
        .also { it.loadMore() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(container: AppContainer, order: ListOrder, onOpenManga: (String) -> Unit, onBack: () -> Unit) {
    val vm = viewModel(key = order.name) { BrowseViewModel(container, order) }
    val state by vm.results.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(order.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PagedResults(state, "Nothing here", "", onOpenManga, vm.results::loadMore, vm.results::loadMore)
        }
    }
}

@Composable
fun PagedResults(
    state: PagedState,
    emptyTitle: String,
    emptyBody: String,
    onOpenManga: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    when {
        state.items.isEmpty() && state.loading -> Loading()
        state.items.isEmpty() && state.error != null -> ErrorMessage(state.error, onRetry)
        state.items.isEmpty() -> EmptyMessage(emptyTitle, emptyBody)
        else -> CoverGrid(
            items = state.items,
            key = { it.id },
            title = { it.title },
            cover = { it.coverUrl },
            subtitle = { state.notes[it.id] },
            onClick = { onOpenManga(it.id) },
            loadingMore = state.loading,
            onLoadMore = if (state.error == null) onLoadMore else null,
        )
    }
}
