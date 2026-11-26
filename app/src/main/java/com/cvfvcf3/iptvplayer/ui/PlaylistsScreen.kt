package com.cvfvcf3.iptvplayer.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cvfvcf3.iptvplayer.MainViewModel
import com.cvfvcf3.iptvplayer.data.PlaylistEntity

@Composable
fun PlaylistsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val selected by vm.playlistId.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var pinStep by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf<PlaylistEntity?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.Default.ArrowBack, "Back") }
            Text("Playlists", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TvButton("＋ Add playlist") { showAdd = true }
        }
        status?.let { Text(it, color = Accent, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp)) }

        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(playlists, key = { it.id }) { p ->
                PlaylistRow(
                    p, p.id == selected,
                    onUse = { vm.selectPlaylist(p.id); onBack() },
                    onRefresh = { vm.refresh(p.id) },
                    onEpg = { vm.refreshEpg(p.id) },
                    onDelete = { confirmDelete = p }
                )
            }
        }

        Text("Parental control", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        Text("Long-press a category (hold OK on a remote) to lock/unlock it.", color = Dim, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            TvButton(if (vm.repo.hasPin()) "Change PIN" else "Set PIN") { pinStep = if (vm.repo.hasPin()) 1 else 2 }
            TvButton("Clear history") { vm.clearHistory() }
        }
    }

    if (showAdd) AddPlaylistDialog(onDismiss = { showAdd = false }, onAdd = { vm.addPlaylist(it); showAdd = false; onBack() })

    if (pinStep == 1) PinDialog("Enter current PIN", check = { vm.repo.checkPin(it) }, onOk = { pinStep = 2 }, onDismiss = { pinStep = 0 })
    if (pinStep == 2) PinDialog(
        "Choose a new 4-digit PIN",
        check = { it.length == 4 },
        onOk = { vm.repo.setPin(it); pinStep = 0 },
        onDismiss = { pinStep = 0 },
        errorText = "Enter 4 digits"
    )

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${p.name}\"?") },
            confirmButton = { TvButton("Delete") { vm.deletePlaylist(p.id); confirmDelete = null } },
            dismissButton = { TvButton("Cancel") { confirmDelete = null } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistRow(
    p: PlaylistEntity, selected: Boolean,
    onUse: () -> Unit, onRefresh: () -> Unit, onEpg: () -> Unit, onDelete: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) CardHi else Card)
            .padding(12.dp)
    ) {
        Text(p.name + if (selected) "  ✓ active" else "", fontWeight = FontWeight.Bold)
        val src = when {
            p.url.startsWith("content://") -> "local file"
            else -> p.url
        }
        Text("${p.type} · $src", color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(top = 8.dp)
        ) {
            TvButton("Use", onClick = onUse)
            TvButton("Refresh", onClick = onRefresh)
            if (p.epgUrl.isNotBlank()) TvButton("EPG", onClick = onEpg)
            TvButton("Delete", onClick = onDelete)
        }
    }
}

@Composable
private fun AddPlaylistDialog(onDismiss: () -> Unit, onAdd: (PlaylistEntity) -> Unit) {
    val ctx = LocalContext.current
    var mode by remember { mutableIntStateOf(0) } // 0 = M3U URL, 1 = local file, 2 = Xtream
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var fileUri by remember { mutableStateOf<Uri?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            fileUri = uri
            if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "Local playlist"
        }
    }

    fun withScheme(s: String) = s.trim().let { if ("://" in it) it else "http://$it" }

    val valid = when (mode) {
        0 -> url.isNotBlank()
        1 -> fileUri != null
        else -> url.isNotBlank() && user.isNotBlank() && pass.isNotBlank()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("M3U URL", "File", "Xtream").forEachIndexed { i, l -> TvChip(l, mode == i) { mode = i } }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                when (mode) {
                    0 -> OutlinedTextField(url, { url = it }, label = { Text("M3U / M3U8 URL") }, singleLine = true)
                    1 -> {
                        TvButton("Choose .m3u / .m3u8 file") { picker.launch(arrayOf("*/*")) }
                        Text(fileUri?.lastPathSegment ?: "No file selected", color = Dim, fontSize = 12.sp)
                    }
                    else -> {
                        OutlinedTextField(url, { url = it }, label = { Text("Server URL (http://host:port)") }, singleLine = true)
                        OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true)
                        OutlinedTextField(pass, { pass = it }, label = { Text("Password") }, singleLine = true)
                    }
                }
                if (mode != 2) OutlinedTextField(epg, { epg = it }, label = { Text("EPG XMLTV URL (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TvButton("Add") {
                if (valid) {
                    val p = when (mode) {
                        0 -> PlaylistEntity(name = name.ifBlank { "Playlist" }, type = "M3U", url = url.trim(), epgUrl = epg.trim())
                        1 -> PlaylistEntity(name = name.ifBlank { "Local playlist" }, type = "M3U", url = fileUri.toString(), epgUrl = epg.trim())
                        else -> PlaylistEntity(
                            name = name.ifBlank { "Xtream" }, type = "XTREAM",
                            url = withScheme(url), username = user.trim(), password = pass.trim()
                        )
                    }
                    onAdd(p)
                }
            }
        },
        dismissButton = { TvButton("Cancel", onClick = onDismiss) }
    )
}
