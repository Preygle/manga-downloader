package com.preygle.mangabinder

import android.Manifest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.preygle.mangabinder.data.ListOrder
import com.preygle.mangabinder.ui.AccountScreen
import com.preygle.mangabinder.ui.BrowseScreen
import com.preygle.mangabinder.ui.DetailsScreen
import com.preygle.mangabinder.ui.DownloadsScreen
import com.preygle.mangabinder.ui.GenreResultsScreen
import com.preygle.mangabinder.ui.GenresScreen
import com.preygle.mangabinder.ui.HomeScreen
import com.preygle.mangabinder.ui.LibraryScreen
import com.preygle.mangabinder.ui.MangaBinderTheme
import com.preygle.mangabinder.ui.ReaderScreen
import com.preygle.mangabinder.ui.SearchScreen
import com.preygle.mangabinder.ui.SettingsScreen
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object GenresRoute
@Serializable object SearchRoute
@Serializable object LibraryRoute
@Serializable object DownloadsRoute
@Serializable object SettingsRoute
@Serializable object AccountRoute
@Serializable data class GenreRoute(val genreId: String)
/** Plain string: enum route arguments are looked up by class name, which R8 renames. */
@Serializable data class BrowseRoute(val order: String)
@Serializable data class DetailsRoute(val mangaId: String)
@Serializable data class ReaderRoute(val mangaId: String, val chapterId: String)

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, "Home", Icons.Default.Home),
    Tab(GenresRoute, "Genres", Icons.Default.Category),
    Tab(SearchRoute, "Search", Icons.Default.Search),
    Tab(LibraryRoute, "Library", Icons.Default.CollectionsBookmark),
    Tab(DownloadsRoute, "Downloads", Icons.Default.Download),
)

class MainActivity : ComponentActivity() {
    /** Set by the reader while it's on screen: called with (volume down?, key held?) instead of changing the volume. */
    var onVolumeKey: ((down: Boolean, held: Boolean) -> Unit)? = null
    private var readerHasVolumeKey = false

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && savedInstanceState == null) {
            // Download progress shows in a notification
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        lifecycleScope.launch { container.updater.check() }
        setContent { MangaBinderTheme { App(container) } }
    }

    override fun onStart() {
        super.onStart()
        container.sync.start()
    }

    override fun onStop() {
        container.sync.stop()
        super.onStop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!down && event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) return super.dispatchKeyEvent(event)
        // Decided when the key goes down and kept until it is released, so one press never does both
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            readerHasVolumeKey = onVolumeKey != null && !soundInUse()
        }
        if (!readerHasVolumeKey) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) onVolumeKey?.invoke(down, event.repeatCount > 0)
        return true
    }

    /** Music or a video is playing (in any app), or there's a call: the volume keys belong to that. */
    private fun soundInUse(): Boolean {
        val audio = getSystemService(AudioManager::class.java)
        return audio.isMusicActive || audio.mode != AudioManager.MODE_NORMAL
    }
}

@Composable
private fun App(container: AppContainer) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val showBar = tabs.any { tab -> destination?.hasRoute(tab.route::class) == true }

    fun openManga(id: String) = nav.navigate(DetailsRoute(id))

    Scaffold(
        bottomBar = {
            if (showBar) NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = destination?.hasRoute(tab.route::class) == true,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = HomeRoute,
            // Screens draw their own top bars; only keep clear of the bottom bar
            modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()),
        ) {
            composable<HomeRoute> {
                HomeScreen(
                    container,
                    onOpenManga = ::openManga,
                    onContinue = { nav.navigate(ReaderRoute(it.progress.mangaId, it.progress.chapterId)) },
                    onSeeAll = { nav.navigate(BrowseRoute(it.name)) },
                    onSearch = { nav.navigate(SearchRoute) { launchSingleTop = true } },
                    onSettings = { nav.navigate(SettingsRoute) },
                    onAccount = { nav.navigate(AccountRoute) },
                )
            }
            composable<SearchRoute> { SearchScreen(container, ::openManga) }
            composable<LibraryRoute> { LibraryScreen(container, ::openManga) }
            composable<DownloadsRoute> { DownloadsScreen(container, ::openManga) }
            composable<SettingsRoute> {
                SettingsScreen(container, onAccount = { nav.navigate(AccountRoute) }, onBack = { nav.popBackStack() })
            }
            composable<AccountRoute> { AccountScreen(container.sync, onBack = { nav.popBackStack() }) }
            composable<GenresRoute> { GenresScreen(container, onOpenGenre = { nav.navigate(GenreRoute(it)) }) }
            composable<GenreRoute> { entry ->
                GenreResultsScreen(container, entry.toRoute<GenreRoute>().genreId, ::openManga, onBack = { nav.popBackStack() })
            }
            composable<BrowseRoute> { entry ->
                BrowseScreen(container, ListOrder.valueOf(entry.toRoute<BrowseRoute>().order), ::openManga, onBack = { nav.popBackStack() })
            }
            composable<DetailsRoute> { entry ->
                val route = entry.toRoute<DetailsRoute>()
                DetailsScreen(
                    container,
                    route.mangaId,
                    onRead = { chapterId -> nav.navigate(ReaderRoute(route.mangaId, chapterId)) },
                    onGenre = { nav.navigate(GenreRoute(it)) },
                    onBack = { nav.popBackStack() },
                )
            }
            composable<ReaderRoute> { entry ->
                val route = entry.toRoute<ReaderRoute>()
                ReaderScreen(container, route.mangaId, route.chapterId, onBack = { nav.popBackStack() })
            }
        }
    }
}
