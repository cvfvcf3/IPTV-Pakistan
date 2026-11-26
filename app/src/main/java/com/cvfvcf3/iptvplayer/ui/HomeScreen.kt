package com.cvfvcf3.iptvplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil.compose.AsyncImage
import com.cvfvcf3.iptvplayer.HomeTab
import com.cvfvcf3.iptvplayer.MainViewModel
import com.cvfvcf3.iptvplayer.data.*
import java.text.SimpleDateFormat
import java.util.Locale

private class PinRequest(val title: String, val onOk: () -> Unit)
private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
fun HomeScreen(vm: MainViewModel, onPlay: (ItemEntity) -> Unit, onPlaylists: () -> Unit) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val group by vm.group.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val pid by vm.playlistId.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val favs by vm.favorites.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val paging = vm.items.collectAsLazyPagingItems()

    var pinReq by remember { mutableStateOf<PinRequest?>(null) }
    var showCats by remember { mutableStateOf(false) }
    var series by remember { mutableStateOf<ItemEntity?>(null) }

    val kind = vm.kindOf(tab)
    val playlistName = playlists.firstOrNull { it.id == pid }?.name ?: "No playlist"

    fun pickGroup(name: String) {
        val key = "$kind|$name"
        if (name.isNotEmpty() && key in locked && key !in vm.unlocked) {
            pinReq = PinRequest("Enter PIN to open \"$name\"") {
                vm.unlocked += key
                vm.group.value = name
                showCats = false
            }
        } else {
            vm.group.value = name
            showCats = false
        }
    }

    fun toggleLock(name: String) {
        if (name.isEmpty()) return
        if (!vm.repo.hasPin()) {
            vm.status.value = "Set a 4-digit PIN first (Settings)"
            return
        }
        pinReq = PinRequest("Enter PIN") { vm.toggleLock(name) }
    }

    fun open(i: ItemEntity) {
        if (i.kind == Kind.SERIES && i.streamUrl.startsWith("series:")) series = i else onPlay(i)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.widthIn(max = 170.dp)) { TvChip("📺 $playlistName", false, onPlaylists) }
            OutlinedTextField(
                value = query,
                onValueChange = { vm.query.value = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search…") },
                leadingIcon = { Icon(Icons.Default.Search, null) }
            )
            IconButton(onClick = onPlaylists, modifier = Modifier.tvFocus(CircleShape)) {
                Icon(Icons.Default.Settings, "Settings")
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(HomeTab.entries.toList()) { t -> TvChip(t.label, t == tab) { vm.setTab(t) } }
        }

        status?.let { Text(it, color = Accent, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp)) }

        if (playlists.isEmpty()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No playlists yet", fontSize = 20.sp)
                Text("Add an M3U URL, a local file or an Xtream account", color = Dim, modifier = Modifier.padding(8.dp))
                TvButton("＋ Add playlist", onClick = onPlaylists)
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f)) {
                val wide = maxWidth >= 720.dp
                val hasCats = tab != HomeTab.FAVORITES && tab != HomeTab.RECENT
                val grid = tab == HomeTab.MOVIES || tab == HomeTab.SERIES
                if (wide && hasCats) {
                    Row {
                        CategoryList(cats, group, locked, kind, ::pickGroup, ::toggleLock, Modifier.width(260.dp).fillMaxHeight())
                        Spacer(Modifier.width(10.dp))
                        ItemsPane(paging, grid, favs, vm, ::open, Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column {
                        if (hasCats) {
                            TvChip("📂 ${group.ifEmpty { "All categories" }}  ▾", false) { showCats = true }
                            Spacer(Modifier.height(8.dp))
                        }
                        ItemsPane(paging, grid, favs, vm, ::open, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }

    if (showCats) {
        AlertDialog(
            onDismissRequest = { showCats = false },
            title = { Text("Categories") },
            text = {
                CategoryList(cats, group, locked, kind, ::pickGroup, ::toggleLock, Modifier.heightIn(max = 400.dp).fillMaxWidth())
            },
            confirmButton = { TvButton("Close") { showCats = false } }
        )
    }

    pinReq?.let { r ->
        PinDialog(
            title = r.title,
            check = { vm.repo.checkPin(it) },
            onOk = { r.onOk(); pinReq = null },
            onDismiss = { pinReq = null }
        )
    }

    series?.let { s ->
        EpisodesDialog(vm, s, onPick = { series = null; onPlay(it) }, onDismiss = { series = null })
    }
}

@Composable
private fun CategoryList(
    cats: List<CategoryRow>,
    selected: String,
    locked: Set<String>,
    kind: String,
    onPick: (String) -> Unit,
    onLong: (String) -> Unit,
    modifier: Modifier
) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(2.dp)) {
        item { CatRow("All", cats.sumOf { it.total }, selected.isEmpty(), false, { onPick("") }, {}) }
        items(cats, key = { it.name }) { c ->
            CatRow(c.name, c.total, selected == c.name, "$kind|${c.name}" in locked, { onPick(c.name) }, { onLong(c.name) })
        }
    }
}

@Composable
private fun CatRow(name: String, count: Int, selected: Boolean, locked: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .tvClickable(onLongClick = onLong, onClick = onClick)
            .background(if (selected) Accent.copy(alpha = 0.35f) else Card)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (locked) {
            Icon(Icons.Default.Lock, null, Modifier.size(16.dp), tint = Accent)
            Spacer(Modifier.width(6.dp))
        }
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        Text("$count", color = Dim, fontSize = 12.sp)
    }
}

@Composable
private fun ItemsPane(
    paging: LazyPagingItems<ItemEntity>,
    grid: Boolean,
    favs: Set<String>,
    vm: MainViewModel,
    onOpen: (ItemEntity) -> Unit,
    modifier: Modifier
) {
    val empty = paging.itemCount == 0 && paging.loadState.refresh is LoadState.NotLoading
    Box(modifier) {
        when {
            empty -> Text("Nothing here yet", color = Dim, modifier = Modifier.align(Alignment.Center))
            grid -> LazyVerticalGrid(
                columns = GridCells.Adaptive(128.dp),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(count = paging.itemCount, key = paging.itemKey { it.id }) { index ->
                    paging[index]?.let { item ->
                        PosterCard(item, item.streamUrl in favs, { onOpen(item) }, { vm.toggleFavorite(item) })
                    }
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(count = paging.itemCount, key = paging.itemKey { it.id }) { index ->
                    paging[index]?.let { item ->
                        ChannelRow(vm, item, item.streamUrl in favs, { onOpen(item) }, { vm.toggleFavorite(item) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(vm: MainViewModel, item: ItemEntity, fav: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .tvClickable(onLongClick = onFav, onClick = onOpen)
            .background(Card)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = item.logo.ifEmpty { null },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            if (item.kind == Kind.LIVE) NowNext(vm, item.tvgId)
        }
        IconButton(onClick = onFav, modifier = Modifier.tvFocus(CircleShape)) {
            Icon(Icons.Default.Star, "Favorite", tint = if (fav) Accent else Dim)
        }
    }
}

@Composable
private fun PosterCard(item: ItemEntity, fav: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    Column(
        Modifier
            .tvClickable(onLongClick = onFav, onClick = onOpen)
            .background(Card)
            .padding(6.dp)
    ) {
        Box {
            AsyncImage(
                model = item.logo.ifEmpty { null },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CardHi)
            )
            if (fav) Icon(Icons.Default.Star, null, tint = Accent, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Lazy EPG lookup: only runs for rows that are actually on screen. */
@Composable
private fun NowNext(vm: MainViewModel, tvgId: String) {
    if (tvgId.isBlank()) return
    val list by produceState<List<EpgEntity>>(emptyList(), tvgId) { value = vm.nowNext(tvgId, 2) }
    val first = list.firstOrNull() ?: return
    val now = System.currentTimeMillis()
    val label = if (first.start <= now) "${hm.format(first.start)}–${hm.format(first.stop)}  ${first.title}"
    else "Next ${hm.format(first.start)}  ${first.title}"
    Text(label, color = Accent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    list.getOrNull(1)?.let { Text("Next: ${it.title}", color = Dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun EpisodesDialog(vm: MainViewModel, series: ItemEntity, onPick: (ItemEntity) -> Unit, onDismiss: () -> Unit) {
    val eps by produceState<List<Episode>?>(null, series) {
        value = try { vm.episodes(series) } catch (_: Exception) { emptyList() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(series.name, maxLines = 2) },
        confirmButton = { TvButton("Close", onClick = onDismiss) },
        text = {
            val l = eps
            if (l == null) CircularProgressIndicator()
            else if (l.isEmpty()) Text("No episodes found")
            else LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(l) { ep ->
                    Text(
                        ep.name,
                        Modifier
                            .fillMaxWidth()
                            .tvClickable { onPick(series.copy(name = ep.name, streamUrl = ep.url, kind = Kind.MOVIE)) }
                            .padding(12.dp)
                    )
                }
            }
        }
    )
}
