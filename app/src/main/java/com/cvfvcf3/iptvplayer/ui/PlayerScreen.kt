package com.cvfvcf3.iptvplayer.ui

import android.app.Activity
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cvfvcf3.iptvplayer.MainViewModel
import com.cvfvcf3.iptvplayer.data.EpgEntity
import com.cvfvcf3.iptvplayer.data.ItemEntity
import com.cvfvcf3.iptvplayer.data.Kind
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Locale

private val RESIZE_MODES = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT,
    AspectRatioFrameLayout.RESIZE_MODE_FILL,
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
)
private val RESIZE_NAMES = listOf("Fit", "Stretch", "Zoom")
private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())

@OptIn(UnstableApi::class)
private fun buildPlayer(ctx: Context, software: Boolean): ExoPlayer {
    val selector = if (software) {
        MediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
            all.filter { !it.hardwareAccelerated }.ifEmpty { all }
        }
    } else MediaCodecSelector.DEFAULT

    val renderers = DefaultRenderersFactory(ctx)
        .setMediaCodecSelector(selector)
        .setEnableDecoderFallback(true)

    val http = DefaultHttpDataSource.Factory()
        .setUserAgent("Mozilla/5.0 (Linux; Android) IPTVPlayer/1.0")
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)

    // Small buffers = low RAM usage on cheap devices
    val load = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 40_000, 1_500, 3_000)
        .setTargetBufferBytes(24 * 1024 * 1024)
        .build()

    return ExoPlayer.Builder(ctx, renderers)
        .setMediaSourceFactory(DefaultMediaSourceFactory(http))
        .setLoadControl(load)
        .build()
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(vm: MainViewModel, item: ItemEntity, startMs: Long, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val isLive = item.kind == Kind.LIVE

    var software by remember { mutableStateOf(false) }
    var resizeIdx by remember { mutableIntStateOf(0) }
    var resumeAt by remember { mutableLongStateOf(startMs) }
    val player = remember(software) { buildPlayer(ctx, software) }

    var isPlaying by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var pos by remember { mutableLongStateOf(0) }
    var dur by remember { mutableLongStateOf(0) }
    var scrub by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.nanoTime()) }
    var dialogType by remember { mutableIntStateOf(-1) }

    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }

    // Immersive fullscreen
    DisposableEffect(Unit) {
        val w = (ctx as? Activity)?.window
        val c = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    // Player lifecycle
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) { isPlaying = p }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) error = null
            }
            override fun onPlayerError(e: PlaybackException) {
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare()
                } else error = "Playback error: ${e.errorCodeName}"
            }
        }
        player.addListener(listener)
        player.setMediaItem(
            MediaItem.fromUri(item.streamUrl),
            if (!isLive && resumeAt > 0) resumeAt else C.TIME_UNSET
        )
        player.prepare()
        player.playWhenReady = true
        if (isLive) vm.saveProgress(item, 0, 0)
        onDispose {
            vm.saveProgress(item, player.currentPosition, player.duration)
            player.removeListener(listener)
            player.release()
        }
    }

    // Periodic resume-position save (movies/series)
    LaunchedEffect(player) {
        while (!isLive) {
            delay(15_000)
            if (player.isPlaying) vm.saveProgress(item, player.currentPosition, player.duration)
        }
    }

    // Seek-bar ticker while controls are visible
    LaunchedEffect(controls, player) {
        while (controls) {
            if (!scrub) pos = player.currentPosition
            dur = player.duration.coerceAtLeast(0)
            delay(500)
        }
    }

    // Auto-hide controls
    LaunchedEffect(controls, lastTouch, isPlaying, dialogType) {
        if (controls && isPlaying && dialogType < 0) {
            delay(5_000)
            controls = false
        }
    }

    // D-pad focus: controls visible -> play button, hidden -> root (catches remote keys)
    LaunchedEffect(controls) {
        runCatching { if (controls) playFocus.requestFocus() else rootFocus.requestFocus() }
    }

    val epg by produceState<List<EpgEntity>>(emptyList(), item.tvgId) {
        if (isLive && item.tvgId.isNotBlank()) value = vm.nowNext(item.tvgId, 5)
    }

    BackHandler(onBack = onExit)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    if (controls) controls = false else { controls = true; lastTouch = System.nanoTime() }
                })
            }
            .focusRequester(rootFocus)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (e.key == Key.Back) return@onKeyEvent false
                if (controls) { lastTouch = System.nanoTime(); return@onKeyEvent false }
                when (e.key) {
                    Key.DirectionLeft -> {
                        if (!isLive) player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                        controls = true; true
                    }
                    Key.DirectionRight -> {
                        if (!isLive) player.seekTo(player.currentPosition + 10_000)
                        controls = true; true
                    }
                    Key.MediaPlayPause -> {
                        if (player.isPlaying) player.pause() else player.play(); true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.DirectionUp, Key.DirectionDown -> {
                        controls = true; true
                    }
                    else -> false
                }
            }
            .focusable()
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    keepScreenOn = true
                    isFocusable = false
                    isFocusableInTouchMode = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = {
                it.player = player
                it.resizeMode = RESIZE_MODES[resizeIdx]
            }
        )

        if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))

        error?.let { msg ->
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(msg, color = Color.White)
                Spacer(Modifier.height(8.dp))
                TvButton("Retry") { error = null; player.prepare(); player.play() }
            }
        }

        if (controls) {
            // ---- top bar ----
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xCC000000)).padding(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onExit, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
                    }
                    Text(item.name, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TvButton("Aspect: ${RESIZE_NAMES[resizeIdx]}") {
                        resizeIdx = (resizeIdx + 1) % RESIZE_MODES.size; lastTouch = System.nanoTime()
                    }
                    TvButton("Audio") { dialogType = C.TRACK_TYPE_AUDIO }
                    TvButton("Subtitles") { dialogType = C.TRACK_TYPE_TEXT }
                    TvButton("Decoder: ${if (software) "SW" else "HW"}") {
                        resumeAt = if (isLive) 0 else player.currentPosition
                        error = null
                        software = !software
                    }
                }
            }

            // ---- bottom bar ----
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC000000)).padding(12.dp)
            ) {
                if (isLive) {
                    epg.take(3).forEachIndexed { i, p ->
                        Text(
                            "${if (i == 0) "NOW " else "NEXT"}  ${hm.format(p.start)}–${hm.format(p.stop)}  ${p.title}",
                            color = if (i == 0) Accent else Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt(pos), color = Color.White, fontSize = 12.sp)
                        Slider(
                            value = if (dur > 0) pos.coerceIn(0, dur).toFloat() else 0f,
                            onValueChange = { scrub = true; pos = it.toLong(); lastTouch = System.nanoTime() },
                            onValueChangeFinished = { player.seekTo(pos); scrub = false },
                            valueRange = 0f..(if (dur > 0) dur.toFloat() else 1f),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        Text(fmt(dur), color = Color.White, fontSize = 12.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                ) {
                    if (!isLive) TvButton("⏪ 10") { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }
                    TvButton(if (isPlaying) "⏸ Pause" else "▶ Play", Modifier.focusRequester(playFocus)) {
                        if (player.isPlaying) player.pause() else player.play()
                        lastTouch = System.nanoTime()
                    }
                    if (!isLive) TvButton("10 ⏩") { player.seekTo(player.currentPosition + 10_000) }
                }
            }
        }
    }

    if (dialogType >= 0) {
        TrackDialog(
            player, dialogType,
            if (dialogType == C.TRACK_TYPE_AUDIO) "Audio track" else "Subtitles"
        ) { dialogType = -1; lastTouch = System.nanoTime() }
    }
}

@Composable
private fun TrackDialog(player: ExoPlayer, type: Int, title: String, onDismiss: () -> Unit) {
    val groups = player.currentTracks.groups.filter { it.type == type }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = { TvButton("Close", onClick = onDismiss) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (type == C.TRACK_TYPE_TEXT) {
                    item {
                        TrackRow("Off", groups.none { it.isSelected }) {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon().setTrackTypeDisabled(type, true).build()
                            onDismiss()
                        }
                    }
                }
                if (groups.isEmpty()) item { Text("No tracks available", color = Dim) }
                groups.forEach { g ->
                    for (i in 0 until g.length) {
                        if (!g.isTrackSupported(i)) continue
                        item {
                            val f = g.getTrackFormat(i)
                            val label = listOfNotNull(f.label, f.language).joinToString(" · ").ifEmpty { "Track ${i + 1}" }
                            TrackRow(label, g.isTrackSelected(i)) {
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(type, false)
                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                                    .build()
                                onDismiss()
                            }
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        (if (selected) "● " else "○ ") + label,
        Modifier.fillMaxWidth().tvClickable(onClick = onClick).padding(12.dp),
        color = if (selected) Accent else Color.White
    )
}
