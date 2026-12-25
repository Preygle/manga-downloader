package com.preygle.mangabinder.account

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.preygle.mangabinder.data.db.AppDatabase
import com.preygle.mangabinder.data.db.LibraryEntry
import com.preygle.mangabinder.data.db.ReadingProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class SyncState(
    val username: String? = null,
    val syncing: Boolean = false,
    val lastSync: Long = 0,
    val error: String? = null,
)

/** Excluded from Android's backups (res/xml): it holds the sign-in. */
private val Context.accountStore by preferencesDataStore("account")

/**
 * Keeps the library and reading progress the same on every device signed in to an account.
 *
 * It syncs when the app opens, every minute while it is on screen, a few seconds after the library
 * changes, soon after reading, and when the app is left with something unsent.
 */
class SyncManager(
    private val context: Context,
    private val client: FirebaseClient,
    private val db: AppDatabase,
    private val scope: CoroutineScope,
    val enabled: Boolean,
) {
    private object Keys {
        val uid = stringPreferencesKey("uid")
        val username = stringPreferencesKey("username")
        val refreshToken = stringPreferencesKey("refresh_token")
    }

    private data class Changes(val library: Long, val progress: Long)

    private val _state = MutableStateFlow(SyncState())
    val state = _state.asStateFlow()
    private val changes = combine(db.library().observeLastChange(), db.progress().observeLastChange(), ::Changes).distinctUntilChanged()
    private val mutex = Mutex()
    private var session: Session? = null
    private var synced: Changes? = null
    private var foreground: Job? = null
    private val restored: Job = scope.launch {
        if (!enabled) return@launch
        val prefs = context.accountStore.data.first()
        val uid = prefs[Keys.uid] ?: return@launch
        session = Session(uid, prefs[Keys.username].orEmpty(), prefs[Keys.refreshToken].orEmpty())
        _state.value = SyncState(username = session?.username)
    }

    /** The app came on screen. */
    fun start() {
        if (!enabled) return
        foreground?.cancel()
        foreground = scope.launch {
            launch { while (true) { sync(); delay(60_000) } }
            launch {
                var pending: Job? = null
                var last: Changes? = null
                changes.collect { now ->
                    val libraryChanged = last != null && last?.library != now.library
                    last = now
                    if (now == synced) return@collect
                    // Reading changes every few seconds: send it in batches, but library changes soon
                    if (libraryChanged) pending?.cancel() else if (pending?.isActive == true) return@collect
                    pending = launch { delay(if (libraryChanged) 3_000 else 15_000); sync() }
                }
            }
        }
    }

    /** The app left the screen: send what other devices don't have yet. */
    fun stop() {
        foreground?.cancel()
        if (enabled) scope.launch { if (session != null && changes.first() != synced) sync() }
    }

    fun syncNow() = scope.launch { sync() }

    /** Throws an [AccountException] or [IOException] to show in the form. */
    suspend fun signIn(username: String, password: String, create: Boolean) {
        val new = client.signIn(username, password, create)
        save(new)
        synced = null
        _state.value = SyncState(username = new.username)
        syncNow()
    }

    suspend fun sendPasswordReset(email: String) = client.sendPasswordReset(email)

    /** Everything stays on this device; it just stops syncing. */
    suspend fun signOut() {
        save(null)
        _state.value = SyncState()
    }

    private suspend fun save(new: Session?) {
        session = new
        context.accountStore.edit {
            if (new == null) it.clear() else {
                it[Keys.uid] = new.uid
                it[Keys.username] = new.username
                it[Keys.refreshToken] = new.refreshToken
            }
        }
    }

    private suspend fun sync() = mutex.withLock {
        restored.join()
        val account = session ?: return@withLock
        fun report(change: (SyncState) -> SyncState) { if (session?.uid == account.uid) _state.update(change) }
        report { it.copy(syncing = true) }
        // Read before the data: a change made meanwhile then counts as not sent yet
        val before = changes.first()
        try {
            val current = client.fresh(account)
            if (session?.uid != account.uid) return@withLock // signed out meanwhile
            if (current.refreshToken != account.refreshToken) save(current) else session = current
            val remote = client.read(current)
            val local = snapshot()
            if (remote != null) apply(remote)
            val merged = if (remote == null) merge(local, SyncData()) else merge(local, remote)
            if (merged != remote) client.write(current, merged)
            // What came from the account is already there; only later local changes are news
            synced = if (remote == null || merge(remote, local) == local) before else changes.first()
            report { it.copy(syncing = false, lastSync = System.currentTimeMillis(), error = null) }
        } catch (e: SignedOutException) {
            save(null)
            _state.value = SyncState(error = e.message)
        } catch (e: CancellationException) {
            report { it.copy(syncing = false) }
            throw e
        } catch (e: IOException) {
            report { it.copy(syncing = false, error = "Offline. It will sync when you're back online.") }
        } catch (e: Exception) {
            report { it.copy(syncing = false, error = e.message ?: "Sync failed. Try again later.") }
        }
    }

    private suspend fun snapshot() = db.withTransaction {
        SyncData(
            manga = db.library().all().associate { it.mangaId to it.toSync() },
            progress = db.progress().recent(SyncData.MAX_PROGRESS).associate {
                it.chapterId to SyncProgress(it.mangaId, it.chapterLabel, it.page, it.pageCount, it.updatedAt)
            },
        )
    }

    /** Takes over what is newer in the account, compared with the database as it is right now. */
    private suspend fun apply(remote: SyncData) = db.withTransaction {
        remote.manga.forEach { (id, manga) ->
            val existing = db.library().get(id)
            if (!(manga beats existing?.toSync())) return@forEach
            db.library().upsert(
                LibraryEntry(
                    mangaId = id,
                    title = manga.title,
                    coverUrl = manga.cover.ifEmpty { null },
                    authors = manga.authors,
                    favorite = manga.fav,
                    addedAt = existing?.addedAt ?: manga.favAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    favoriteAt = manga.favAt,
                )
            )
        }
        remote.progress.forEach { (id, p) ->
            val existing = db.progress().get(id)?.let { SyncProgress(it.mangaId, it.chapterLabel, it.page, it.pageCount, it.updatedAt) }
            if (p beats existing) db.progress().upsert(ReadingProgress(id, p.m, p.label, p.page, p.pages, p.at))
        }
    }

    private fun LibraryEntry.toSync() = SyncManga(title, coverUrl.orEmpty(), authors, favorite, favoriteAt)
}
