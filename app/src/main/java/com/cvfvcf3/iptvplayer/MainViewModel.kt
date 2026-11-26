package com.cvfvcf3.iptvplayer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import com.cvfvcf3.iptvplayer.data.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class HomeTab(val label: String) {
    LIVE("Live TV"), MOVIES("Movies"), SERIES("Series"), FAVORITES("★ Favorites"), RECENT("Recent")
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repository(app)
    private val dao = repo.dao

    val playlistId = MutableStateFlow(repo.selectedPlaylist)
    val tab = MutableStateFlow(HomeTab.LIVE)
    val group = MutableStateFlow("")
    val query = MutableStateFlow("")
    val status = MutableStateFlow<String?>(null)

    /** Categories the user unlocked with the PIN during this session. */
    val unlocked = mutableSetOf<String>()

    val playlists = dao.playlists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class Args(val p: Long, val t: HomeTab, val g: String, val q: String)

    val items: Flow<PagingData<ItemEntity>> =
        combine(playlistId, tab, group, query.debounce(250)) { p, t, g, q -> Args(p, t, g, q.trim()) }
            .distinctUntilChanged()
            .flatMapLatest { a ->
                Pager(PagingConfig(pageSize = 40, prefetchDistance = 20, enablePlaceholders = false, maxSize = 400)) {
                    when (a.t) {
                        HomeTab.LIVE -> dao.paged(a.p, Kind.LIVE, a.g, a.q)
                        HomeTab.MOVIES -> dao.paged(a.p, Kind.MOVIE, a.g, a.q)
                        HomeTab.SERIES -> dao.paged(a.p, Kind.SERIES, a.g, a.q)
                        HomeTab.FAVORITES -> dao.favorites(a.p, a.q)
                        HomeTab.RECENT -> dao.recent(a.p, a.q)
                    }
                }.flow
            }
            .cachedIn(viewModelScope)

    val categories: StateFlow<List<CategoryRow>> = combine(playlistId, tab) { p, t -> p to t }
        .flatMapLatest { (p, t) ->
            if (t == HomeTab.FAVORITES || t == HomeTab.RECENT) flowOf(emptyList())
            else dao.categories(p, kindOf(t))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val locked: StateFlow<Set<String>> = playlistId
        .flatMapLatest { dao.locked(it) }
        .map { l -> l.map { "${it.kind}|${it.groupTitle}" }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favorites: StateFlow<Set<String>> = dao.favoriteUrls()
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    init {
        viewModelScope.launch {
            val list = dao.playlists().first()
            if (list.none { it.id == playlistId.value }) selectPlaylist(list.firstOrNull()?.id ?: 0)
        }
    }

    fun kindOf(t: HomeTab) = when (t) {
        HomeTab.MOVIES -> Kind.MOVIE
        HomeTab.SERIES -> Kind.SERIES
        else -> Kind.LIVE
    }

    fun setTab(t: HomeTab) { group.value = ""; tab.value = t }

    fun selectPlaylist(id: Long) {
        repo.selectedPlaylist = id
        group.value = ""
        playlistId.value = id
    }

    fun addPlaylist(p: PlaylistEntity) = viewModelScope.launch {
        val id = dao.insertPlaylist(p)
        selectPlaylist(id)
        refresh(id)
    }

    fun refresh(id: Long) = viewModelScope.launch {
        try {
            status.value = "Loading playlist…"
            repo.importPlaylist(id) { status.value = it }
            status.value = "Playlist updated"
            val epg = dao.playlist(id)?.epgUrl.orEmpty()
            if (epg.isNotBlank()) {
                try {
                    repo.refreshEpg(epg) { status.value = it }
                    status.value = "EPG updated"
                } catch (e: Exception) {
                    status.value = "EPG failed: ${e.message}"
                }
            }
        } catch (e: Exception) {
            status.value = "Error: ${e.message}"
        }
        delay(3000)
        status.value = null
    }

    fun refreshEpg(id: Long) = viewModelScope.launch {
        try {
            val epg = dao.playlist(id)?.epgUrl.orEmpty()
            repo.refreshEpg(epg) { status.value = it }
            status.value = "EPG updated"
        } catch (e: Exception) {
            status.value = "EPG failed: ${e.message}"
        }
        delay(3000)
        status.value = null
    }

    fun deletePlaylist(id: Long) = viewModelScope.launch {
        dao.clearItems(id)
        dao.clearLocked(id)
        dao.deletePlaylist(id)
        if (playlistId.value == id) selectPlaylist(playlists.value.firstOrNull { it.id != id }?.id ?: 0)
    }

    fun toggleFavorite(i: ItemEntity) = viewModelScope.launch {
        if (i.streamUrl in favorites.value) dao.removeFavorite(i.streamUrl)
        else dao.addFavorite(FavoriteEntity(i.streamUrl))
    }

    fun toggleLock(name: String) = viewModelScope.launch {
        val l = LockedEntity(playlistId.value, kindOf(tab.value), name)
        val key = "${l.kind}|$name"
        if (key in locked.value) dao.unlock(l) else {
            dao.lock(l)
            unlocked.remove(key)
        }
    }

    fun saveProgress(i: ItemEntity, pos: Long, dur: Long) {
        viewModelScope.launch {
            dao.saveHistory(
                HistoryEntity(
                    i.streamUrl,
                    if (i.kind == Kind.LIVE) 0 else pos.coerceAtLeast(0),
                    dur.coerceAtLeast(0),
                    System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun startPosition(i: ItemEntity): Long {
        if (i.kind == Kind.LIVE) return 0
        val h = dao.history(i.streamUrl) ?: return 0
        return if (h.durationMs > 0 && h.positionMs > h.durationMs - 15_000) 0 else h.positionMs
    }

    fun clearHistory() = viewModelScope.launch { dao.clearHistory() }

    suspend fun nowNext(tvgId: String, limit: Int) = dao.nowNext(tvgId, System.currentTimeMillis(), limit)

    suspend fun episodes(i: ItemEntity): List<Episode> {
        val p = dao.playlist(i.playlistId) ?: return emptyList()
        return repo.xtream.episodes(p, i.streamUrl.removePrefix("series:"))
    }
}
