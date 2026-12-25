package com.preygle.mangabinder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.data.ListOrder
import com.preygle.mangabinder.data.Manga
import com.preygle.mangabinder.data.db.ContinueReading
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val ListOrder.title: String
    get() = when (this) {
        ListOrder.POPULAR -> "Popular"
        ListOrder.LATEST -> "Latest updates"
        ListOrder.TOP_RATED -> "Top rated"
        ListOrder.NEW -> "New on MangaDex"
    }

class HomeViewModel(private val c: AppContainer) : ViewModel() {
    val continueReading = c.db.progress().observeContinueReading()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _sections = MutableStateFlow<Map<ListOrder, UiState<List<Manga>>>>(
        ListOrder.entries.associateWith { UiState.Loading }
    )
    val sections = _sections.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    private var loadJob: Job? = null

    init {
        // Reload whenever the language or content filter changes
        viewModelScope.launch {
            c.settings.settings.map { it.filters }.distinctUntilChanged().collect { load() }
        }
    }

    fun refresh() {
        _refreshing.value = true
        load()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val filters = c.settings.settings.first().filters
            val index = if (filters.completeOnly) c.catalog.index(filters.language) else null
            ListOrder.entries.map { order ->
                launch {
                    if (_sections.value[order] !is UiState.Ready) _sections.update { it + (order to UiState.Loading) }
                    val result = runCatching {
                        if (index == null) c.api.list(order, filters).items
                        else c.api.list(order, filters, limit = 60).items.filter { index.missing(it) == null }.take(20)
                    }
                    _sections.update {
                        it + (order to result.fold({ list -> UiState.Ready(list) }, { e -> UiState.Error(e.userMessage()) }))
                    }
                }
            }.forEach { it.join() }
            _refreshing.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    container: AppContainer,
    onOpenManga: (String) -> Unit,
    onContinue: (ContinueReading) -> Unit,
    onSeeAll: (ListOrder) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onAccount: () -> Unit,
) {
    val vm = viewModel { HomeViewModel(container) }
    val continueReading by vm.continueReading.collectAsStateWithLifecycle()
    val sections by vm.sections.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MangaBinder") },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Search") }
                    if (container.sync.enabled) IconButton(onClick = onAccount) { Icon(Icons.Default.AccountCircle, "Account") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            // The update banner and "Continue reading" load after the list is shown and are inserted above
            // its first row, out of view; scroll up to them if the user is still at the top
            val listState = rememberLazyListState()
            val update = updateOffer(container.updater)
            val rowsOnTop = listOf(update != null, continueReading.isNotEmpty()).count { it }
            LaunchedEffect(rowsOnTop) {
                if (rowsOnTop > 0 && listState.firstVisibleItemIndex <= rowsOnTop) listState.scrollToItem(0)
            }
            LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                if (update != null) item(key = "update") { UpdateBanner(container.updater, update) }
                if (continueReading.isNotEmpty()) {
                    item(key = "continue") {
                        Section("Continue reading", onSeeAll = null) {
                            items(continueReading, key = { it.progress.chapterId }) { entry ->
                                MangaCard(
                                    title = entry.title,
                                    coverUrl = entry.coverUrl,
                                    subtitle = entry.progress.chapterLabel.substringBefore(':'),
                                    onClick = { onContinue(entry) },
                                    modifier = Modifier.width(112.dp),
                                )
                            }
                        }
                    }
                }
                ListOrder.entries.forEach { order ->
                    item(key = order.name) {
                        val state = sections[order] ?: UiState.Loading
                        Section(order.title, onSeeAll = { onSeeAll(order) }) {
                            when (state) {
                                is UiState.Ready -> items(state.data, key = { it.id }) { manga ->
                                    MangaCard(
                                        manga.title, manga.coverUrl, { onOpenManga(manga.id) },
                                        Modifier.width(112.dp),
                                    )
                                }
                                is UiState.Error -> item {
                                    Text(
                                        state.message,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(vertical = 24.dp),
                                    )
                                }
                                UiState.Loading -> item {
                                    Box(Modifier.width(112.dp).height(190.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(
    title: String,
    onSeeAll: (() -> Unit)?,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (onSeeAll != null) TextButton(onClick = onSeeAll) { Text("See all") }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}
