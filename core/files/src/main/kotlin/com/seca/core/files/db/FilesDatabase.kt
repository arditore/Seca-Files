package com.seca.core.files.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val path: String,
    val name: String,
    val isDirectory: Boolean,
    val addedAt: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val usedAt: Long,
)

/** An operation under way; a row still here when the app starts again is one that was interrupted. */
@Entity(tableName = "running_operations")
data class RunningOperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val items: Int,
    val destination: String?,
    val startedAt: Long,
)

/** A copy being written under its temporary name; a row still here is a half-written file to remove. */
@Entity(tableName = "partial_files")
data class PartialFileEntity(
    @PrimaryKey val path: String,
    val createdAt: Long,
)

@Dao
interface FavoritesDao {
    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun observe(): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    suspend fun all(): List<FavoriteEntity>

    @Upsert
    suspend fun put(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE path = :path")
    suspend fun remove(path: String)

    /**
     * Everything at [path] or under it: a folder that goes takes the favourites inside it along.
     *
     * Compared by prefix rather than with `LIKE`, where `_` is a wildcard: `IMG_2024` would also
     * have matched `IMGX2024`.
     */
    @Query("DELETE FROM favorites WHERE path = :path OR substr(path, 1, length(:path) + 1) = :path || '/'")
    suspend fun removeTree(path: String)

    /**
     * A move or a rename: [from] and everything under it now live under [to].
     *
     * One statement, so a favourite is never seen half-moved. `substr` keeps whatever followed the
     * old prefix, which is how a favourite deep inside a renamed folder keeps pointing at itself.
     */
    @Query(
        "UPDATE OR REPLACE favorites SET path = :to || substr(path, length(:from) + 1), " +
            "name = CASE WHEN path = :from THEN :toName ELSE name END " +
            "WHERE path = :from OR substr(path, 1, length(:from) + 1) = :from || '/'",
    )
    suspend fun move(from: String, to: String, toName: String)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY usedAt DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<SearchHistoryEntity>>

    @Upsert
    suspend fun put(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE `query` = :query")
    suspend fun remove(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clear()

    /** Keeps the most recent [keep] and forgets the rest: a history is a convenience, not an archive. */
    @Query("DELETE FROM search_history WHERE `query` NOT IN (SELECT `query` FROM search_history ORDER BY usedAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int)
}

@Dao
interface JournalDao {
    @Upsert
    suspend fun begin(operation: RunningOperationEntity): Long

    @Query("DELETE FROM running_operations WHERE id = :id")
    suspend fun end(id: Long)

    @Query("SELECT * FROM running_operations")
    suspend fun running(): List<RunningOperationEntity>

    @Query("DELETE FROM running_operations")
    suspend fun clearRunning()

    @Upsert
    suspend fun partial(file: PartialFileEntity)

    @Query("DELETE FROM partial_files WHERE path = :path")
    suspend fun partialDone(path: String)

    @Query("SELECT * FROM partial_files")
    suspend fun partials(): List<PartialFileEntity>

    @Query("DELETE FROM partial_files")
    suspend fun clearPartials()
}

@Database(
    entities = [FavoriteEntity::class, SearchHistoryEntity::class, RunningOperationEntity::class, PartialFileEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class FilesDatabase : RoomDatabase() {
    abstract fun favorites(): FavoritesDao
    abstract fun searchHistory(): SearchHistoryDao
    abstract fun journal(): JournalDao

    companion object {
        /**
         * The app's one database, in its private storage: no other app can read which files are
         * favourites or what was searched for, and it is excluded from every backup that leaves
         * the phone by the app's data-extraction rules.
         */
        fun open(context: Context): FilesDatabase =
            Room.databaseBuilder(context.applicationContext, FilesDatabase::class.java, "files.db").build()

        fun inMemory(context: Context): FilesDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, FilesDatabase::class.java).allowMainThreadQueries().build()
    }
}
