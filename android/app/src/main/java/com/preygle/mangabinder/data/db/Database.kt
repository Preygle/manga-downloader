package com.preygle.mangabinder.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** A manga the user saved or downloaded from; a snapshot so it shows offline too. */
@Entity(tableName = "library")
data class LibraryEntry(
    @PrimaryKey val mangaId: String,
    val title: String,
    val coverUrl: String?,
    val authors: String,
    val favorite: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    /** When `favorite` last changed (0 = never), so the newest change wins when devices sync. */
    @ColumnInfo(defaultValue = "0") val favoriteAt: Long = 0,
)

enum class DownloadState { QUEUED, DOWNLOADING, DONE, FAILED }

@Entity(tableName = "downloads")
data class ChapterDownload(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val volume: String?,
    val number: String?,
    val title: String?,
    val state: DownloadState = DownloadState.QUEUED,
    val pagesDone: Int = 0,
    val pagesTotal: Int = 0,
    val error: String? = null,
    val queuedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "progress")
data class ReadingProgress(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val chapterLabel: String,
    val page: Int,
    val pageCount: Int,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class ContinueReading(
    @Embedded val progress: ReadingProgress,
    val title: String,
    val coverUrl: String?,
)

data class LibraryItem(
    @Embedded val entry: LibraryEntry,
    val downloaded: Int,
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library WHERE mangaId = :id")
    suspend fun get(id: String): LibraryEntry?

    @Query("SELECT * FROM library WHERE mangaId = :id")
    fun observe(id: String): Flow<LibraryEntry?>

    @Upsert
    suspend fun upsert(entry: LibraryEntry)

    @Query("SELECT * FROM library")
    suspend fun all(): List<LibraryEntry>

    @Query("SELECT COALESCE(MAX(favoriteAt), 0) FROM library")
    fun observeLastChange(): Flow<Long>

    @Query(
        """SELECT library.*, (SELECT COUNT(*) FROM downloads d WHERE d.mangaId = library.mangaId AND d.state = 'DONE')
           AS downloaded FROM library
           WHERE favorite = 1 OR mangaId IN (SELECT mangaId FROM downloads)
           ORDER BY addedAt DESC"""
    )
    fun observeLibrary(): Flow<List<LibraryItem>>
}

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(downloads: List<ChapterDownload>)

    @Query("SELECT * FROM downloads ORDER BY queuedAt, mangaId")
    fun observeAll(): Flow<List<ChapterDownload>>

    @Query("SELECT * FROM downloads WHERE mangaId = :mangaId")
    fun observeForManga(mangaId: String): Flow<List<ChapterDownload>>

    @Query("SELECT * FROM downloads WHERE chapterId = :chapterId")
    suspend fun get(chapterId: String): ChapterDownload?

    @Query("SELECT * FROM downloads WHERE mangaId = :mangaId AND state = 'DONE'")
    suspend fun done(mangaId: String): List<ChapterDownload>

    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' ORDER BY queuedAt LIMIT 1")
    suspend fun nextQueued(): ChapterDownload?

    @Query("UPDATE downloads SET state = :state, error = :error WHERE chapterId = :chapterId")
    suspend fun setState(chapterId: String, state: DownloadState, error: String? = null)

    @Query("UPDATE downloads SET pagesDone = :done, pagesTotal = :total WHERE chapterId = :chapterId")
    suspend fun setProgress(chapterId: String, done: Int, total: Int)

    /** Downloads interrupted by the app being killed go back in the queue. */
    @Query("UPDATE downloads SET state = 'QUEUED' WHERE state = 'DOWNLOADING'")
    suspend fun requeueInterrupted()

    @Query("UPDATE downloads SET state = 'QUEUED', error = NULL WHERE state = 'FAILED'")
    suspend fun retryFailed()

    @Query("DELETE FROM downloads WHERE chapterId = :chapterId")
    suspend fun delete(chapterId: String)

    @Query("DELETE FROM downloads WHERE mangaId = :mangaId")
    suspend fun deleteManga(mangaId: String)
}

@Dao
interface ProgressDao {
    @Upsert
    suspend fun upsert(progress: ReadingProgress)

    @Query("SELECT * FROM progress ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ReadingProgress>

    @Query("SELECT COALESCE(MAX(updatedAt), 0) FROM progress")
    fun observeLastChange(): Flow<Long>

    @Query("SELECT * FROM progress WHERE chapterId = :chapterId")
    suspend fun get(chapterId: String): ReadingProgress?

    @Query("SELECT * FROM progress WHERE mangaId = :mangaId")
    fun observeForManga(mangaId: String): Flow<List<ReadingProgress>>

    /** The last chapter opened in each manga, most recent first. */
    @Query(
        """SELECT progress.*, library.title AS title, library.coverUrl AS coverUrl FROM progress
           JOIN library ON library.mangaId = progress.mangaId
           WHERE progress.updatedAt = (SELECT MAX(p.updatedAt) FROM progress p WHERE p.mangaId = progress.mangaId)
           ORDER BY progress.updatedAt DESC LIMIT 20"""
    )
    fun observeContinueReading(): Flow<List<ContinueReading>>
}

@Database(entities = [LibraryEntry::class, ChapterDownload::class, ReadingProgress::class], version = 2)
abstract class AppDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun downloads(): DownloadDao
    abstract fun progress(): ProgressDao

    companion object {
        /** Adds `favoriteAt`. Manga saved before it existed count as saved when they were added. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library ADD COLUMN favoriteAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE library SET favoriteAt = addedAt WHERE favorite = 1")
            }
        }
    }
}
