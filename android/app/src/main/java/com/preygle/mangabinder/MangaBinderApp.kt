package com.preygle.mangabinder

import android.app.Application
import android.content.Context
import androidx.room.Room
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.preygle.mangabinder.account.FirebaseClient
import com.preygle.mangabinder.account.FirebaseConfig
import com.preygle.mangabinder.account.SyncManager
import com.preygle.mangabinder.data.Catalog
import com.preygle.mangabinder.data.GenreGuide
import com.preygle.mangabinder.data.Library
import com.preygle.mangabinder.data.MangaDexApi
import com.preygle.mangabinder.data.SettingsStore
import com.preygle.mangabinder.data.db.AppDatabase
import com.preygle.mangabinder.export.Exporter
import com.preygle.mangabinder.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Everything the app shares, created once. */
class AppContainer(context: Context) {
    /** MangaDex asks clients to identify themselves and not pretend to be a browser. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "MangaBinder/${BuildConfig.VERSION_NAME} (Android; +$REPO_URL)")
                    .build()
            )
        }
        .build()

    val api = MangaDexApi(http)
    val db: AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "mangabinder.db")
        .addMigrations(AppDatabase.MIGRATION_1_2).build()
    val settings = SettingsStore(context)
    val library = Library(context, db)
    val exporter = Exporter(context, library)
    val updater = Updater(context, http, BuildConfig.VERSION_NAME)
    val genres = GenreGuide(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val catalog = Catalog(http, context.filesDir, scope)

    private val firebase = FirebaseConfig(BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_TEST_HOST)
    val sync = SyncManager(context, FirebaseClient(http, firebase), db, scope, firebase.enabled)

    companion object {
        const val REPO_URL = "https://github.com/Preygle/manga-downloader"
    }
}

class MangaBinderApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.http })) }
            .crossfade(true)
            .build()
}

val Context.container: AppContainer get() = (applicationContext as MangaBinderApp).container
