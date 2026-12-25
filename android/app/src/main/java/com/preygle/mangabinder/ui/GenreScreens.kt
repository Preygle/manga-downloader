package com.preygle.mangabinder.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.preygle.mangabinder.AppContainer
import com.preygle.mangabinder.data.Genre
import com.preygle.mangabinder.data.ListOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Every genre in groups, each with a cover that represents it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenresScreen(container: AppContainer, onOpenGenre: (String) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Genres") }) }) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(165.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            container.genres.groups.forEach { group ->
                item(key = group.name, span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(start = 4.dp, top = 12.dp)) {
                        Text(group.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            group.blurb,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(group.genres, key = { it.id }) { GenreCard(it, onClick = { onOpenGenre(it.id) }) }
            }
        }
    }
}

@Composable
private fun GenreCard(genre: Genre, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.height(96.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(genre.cover, genre.example ?: genre.name, Modifier.height(96.dp))
            Column(Modifier.padding(horizontal = 10.dp)) {
                Text(genre.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    genre.blurb,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** What to list: titles with any or all of some genres, in some order. */
data class GenreQuery(val ids: List<String>, val matchAll: Boolean = true, val order: ListOrder = ListOrder.POPULAR)

class GenreViewModel(private val c: AppContainer, genreId: String) : ViewModel() {
    private val _query = MutableStateFlow(GenreQuery(listOf(genreId)))
    val query = _query.asStateFlow()
    val results = PagedLoader(viewModelScope, c) { filters, offset ->
        val q = _query.value
        c.api.byGenre(q.ids, q.matchAll, q.order, filters, offset, 60)
    }

    init {
        viewModelScope.launch {
            combine(_query, c.settings.settings.map { it.filters }) { q, f -> q to f }
                .distinctUntilChanged()
                .collect { results.reset() }
        }
    }

    fun setOrder(order: ListOrder) = _query.update { it.copy(order = order) }
    val completeOnly = c.settings.settings.map { it.completeOnly }.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setCompleteOnly(on: Boolean) = viewModelScope.launch { c.settings.update { it.copy(completeOnly = on) } }
    fun setMatchAll(all: Boolean) = _query.update { it.copy(matchAll = all) }
    /** Adds or removes a genre; the last one stays. */
    fun toggle(id: String) = _query.update { q ->
        if (id !in q.ids) q.copy(ids = q.ids + id) else if (q.ids.size > 1) q.copy(ids = q.ids - id) else q
    }
}

/** Titles of a genre; more genres can be combined with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenreResultsScreen(container: AppContainer, genreId: String, onOpenManga: (String) -> Unit, onBack: () -> Unit) {
    val vm = viewModel(key = genreId) { GenreViewModel(container, genreId) }
    val query by vm.query.collectAsStateWithLifecycle()
    val state by vm.results.state.collectAsStateWithLifecycle()
    val selected = query.ids.mapNotNull(container.genres::byId)
    val completeOnly by vm.completeOnly.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(selected.joinToString(if (query.matchAll) " + " else " or ") { it.name }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OrderChip(query.order, vm::setOrder)
                FilterChip(completeOnly, onClick = { vm.setCompleteOnly(!completeOnly) }, label = { Text("All chapters") })
                if (selected.size > 1) {
                    FilterChip(query.matchAll, onClick = { vm.setMatchAll(true) }, label = { Text("All of") })
                    FilterChip(!query.matchAll, onClick = { vm.setMatchAll(false) }, label = { Text("Any of") })
                    selected.forEach { genre ->
                        InputChip(
                            selected = true,
                            onClick = { vm.toggle(genre.id) },
                            label = { Text(genre.name) },
                            trailingIcon = { Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp)) },
                        )
                    }
                }
                AssistChip(
                    onClick = { picking = true },
                    label = { Text("Combine genres") },
                    leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) },
                )
            }
            PagedResults(
                state,
                "No titles found",
                if (query.matchAll && selected.size > 1) "Nothing is in all of these genres. Try \"Any of\", or fewer genres."
                else "Nothing matches your language and content settings.",
                onOpenManga, vm.results::loadMore, vm.results::loadMore,
            )
        }
    }
    if (picking) GenrePicker(container, query.ids, vm::toggle, onDismiss = { picking = false })
}

@Composable
private fun OrderChip(order: ListOrder, onOrder: (ListOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        AssistChip(
            onClick = { open = true },
            label = { Text(order.title) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, "Sort by") },
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            ListOrder.entries.forEach { DropdownMenuItem(text = { Text(it.title) }, onClick = { open = false; onOrder(it) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GenrePicker(container: AppContainer, selected: List<String>, onToggle: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            container.genres.groups.forEach { group ->
                Text(group.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.genres.forEach { FilterChip(it.id in selected, onClick = { onToggle(it.id) }, label = { Text(it.name) }) }
                }
            }
        }
    }
}
