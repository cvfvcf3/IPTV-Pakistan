package com.cvfvcf3.iptvplayer.data

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.*
import kotlinx.coroutines.flow.Flow

object Kind {
    const val LIVE = "LIVE"
    const val MOVIE = "MOVIE"
    const val SERIES = "SERIES"
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,            // "M3U" or "XTREAM"
    val url: String,             // M3U url / content:// uri / Xtream server url
    val username: String = "",
    val password: String = "",
    val epgUrl: String = "",
    val updatedAt: Long = 0
)

@Entity(
    tableName = "items",
    indices = [Index("playlistId", "kind", "groupTitle"), Index("streamUrl"), Index("tvgId")]
)
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val kind: String,
    val name: String,
    val groupTitle: String,
    val logo: String,
    val streamUrl: String,
    val tvgId: String
)

@Entity(tableName = "favorites")
data class FavoriteEntity(@PrimaryKey val streamUrl: String)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val streamUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val watchedAt: Long
)

@Entity(tableName = "locked", primaryKeys = ["playlistId", "kind", "groupTitle"])
data class LockedEntity(val playlistId: Long, val kind: String, val groupTitle: String)

@Entity(tableName = "epg", indices = [Index("channelId", "start")])
data class EpgEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelId: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String
)

data class CategoryRow(val name: String, val total: Int)

private const val NOT_LOCKED =
    "NOT EXISTS (SELECT 1 FROM locked l WHERE l.playlistId = items.playlistId " +
        "AND l.kind = items.kind AND l.groupTitle = items.groupTitle)"

@Dao
interface AppDao {
    // ---- playlists ----
    @Insert suspend fun insertPlaylist(p: PlaylistEntity): Long
    @Update suspend fun updatePlaylist(p: PlaylistEntity)
    @Query("SELECT * FROM playlists ORDER BY id") fun playlists(): Flow<List<PlaylistEntity>>
    @Query("SELECT * FROM playlists WHERE id = :id") suspend fun playlist(id: Long): PlaylistEntity?
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun deletePlaylist(id: Long)
    @Query("DELETE FROM items WHERE playlistId = :id") suspend fun clearItems(id: Long)
    @Query("DELETE FROM locked WHERE playlistId = :id") suspend fun clearLocked(id: Long)
    @Insert suspend fun insertItems(items: List<ItemEntity>)

    // ---- browsing (paged) ----
    @Query(
        "SELECT groupTitle AS name, COUNT(*) AS total FROM items " +
            "WHERE playlistId = :pid AND kind = :kind GROUP BY groupTitle ORDER BY groupTitle COLLATE NOCASE"
    )
    fun categories(pid: Long, kind: String): Flow<List<CategoryRow>>

    @Query(
        "SELECT * FROM items WHERE playlistId = :pid AND kind = :kind " +
            "AND ((:grp <> '' AND groupTitle = :grp) OR (:grp = '' AND " + NOT_LOCKED + ")) " +
            "AND name LIKE '%' || :q || '%' ORDER BY id"
    )
    fun paged(pid: Long, kind: String, grp: String, q: String): PagingSource<Int, ItemEntity>

    @Query(
        "SELECT * FROM items WHERE playlistId = :pid AND streamUrl IN (SELECT streamUrl FROM favorites) " +
            "AND name LIKE '%' || :q || '%' AND " + NOT_LOCKED + " ORDER BY name COLLATE NOCASE"
    )
    fun favorites(pid: Long, q: String): PagingSource<Int, ItemEntity>

    @Query(
        "SELECT items.* FROM items INNER JOIN history h ON h.streamUrl = items.streamUrl " +
            "WHERE items.playlistId = :pid AND items.name LIKE '%' || :q || '%' AND " + NOT_LOCKED +
            " ORDER BY h.watchedAt DESC LIMIT 60"
    )
    fun recent(pid: Long, q: String): PagingSource<Int, ItemEntity>

    // ---- favorites / history / locks ----
    @Query("SELECT streamUrl FROM favorites") fun favoriteUrls(): Flow<List<String>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addFavorite(f: FavoriteEntity)
    @Query("DELETE FROM favorites WHERE streamUrl = :u") suspend fun removeFavorite(u: String)

    @Query("SELECT * FROM history WHERE streamUrl = :u") suspend fun history(u: String): HistoryEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveHistory(h: HistoryEntity)
    @Query("DELETE FROM history") suspend fun clearHistory()

    @Query("SELECT * FROM locked WHERE playlistId = :pid") fun locked(pid: Long): Flow<List<LockedEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun lock(l: LockedEntity)
    @Delete suspend fun unlock(l: LockedEntity)

    // ---- EPG ----
    @Insert suspend fun insertEpg(list: List<EpgEntity>)
    @Query("DELETE FROM epg") suspend fun clearEpg()
    @Query("SELECT * FROM epg WHERE channelId = :id AND stop > :now ORDER BY start LIMIT :lim")
    suspend fun nowNext(id: String, now: Long, lim: Int): List<EpgEntity>
}

@Database(
    entities = [
        PlaylistEntity::class, ItemEntity::class, FavoriteEntity::class,
        HistoryEntity::class, LockedEntity::class, EpgEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "iptv.db")
                .fallbackToDestructiveMigration()
                .build()
                .also { inst = it }
        }
    }
}
