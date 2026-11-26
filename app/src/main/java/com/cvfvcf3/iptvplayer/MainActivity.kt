package com.cvfvcf3.iptvplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.cvfvcf3.iptvplayer.data.ItemEntity
import com.cvfvcf3.iptvplayer.ui.*
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object Playlists : Screen
    data class Player(val item: ItemEntity, val startMs: Long) : Screen
}

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            IptvTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App(vm)
                }
            }
        }
    }
}

@Composable
private fun App(vm: MainViewModel) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val scope = rememberCoroutineScope()

    fun play(item: ItemEntity) {
        scope.launch { screen = Screen.Player(item, vm.startPosition(item)) }
    }

    when (val s = screen) {
        Screen.Home -> HomeScreen(vm, onPlay = ::play, onPlaylists = { screen = Screen.Playlists })
        Screen.Playlists -> {
            BackHandler { screen = Screen.Home }
            PlaylistsScreen(vm) { screen = Screen.Home }
        }
        is Screen.Player -> PlayerScreen(vm, s.item, s.startMs) { screen = Screen.Home }
    }
}
