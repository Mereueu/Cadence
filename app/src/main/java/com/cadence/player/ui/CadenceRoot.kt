package com.cadence.player.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.cadence.player.ui.theme.UiStyle
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.ExperimentalSharedTransitionApi
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.MusicViewModel
import com.cadence.player.R
import com.cadence.player.data.Song
import com.cadence.player.ui.player.PlayerScreen
import com.cadence.player.ui.player.QueueScreen
import com.cadence.player.ui.screens.AlbumScreen
import com.cadence.player.ui.screens.AlbumsScreen
import com.cadence.player.ui.screens.ArtistScreen
import com.cadence.player.ui.screens.ArtistsScreen
import com.cadence.player.ui.screens.EqualizerScreen
import com.cadence.player.ui.screens.FolderScreen
import com.cadence.player.ui.screens.FoldersScreen
import com.cadence.player.ui.screens.GenreScreen
import com.cadence.player.ui.screens.GenresScreen
import com.cadence.player.ui.screens.PlaylistScreen
import com.cadence.player.ui.screens.PlaylistsScreen
import com.cadence.player.ui.screens.RadioScreen
import com.cadence.player.ui.theme.LineIcons
import com.cadence.player.ui.dj.DjScreen
import com.cadence.player.ui.theme.circleGlow
import com.cadence.player.ui.theme.hifiKey
import com.cadence.player.ui.custom.AccentSource
import com.cadence.player.ui.custom.Backdrop
import com.cadence.player.ui.custom.HomeDashboard
import com.cadence.player.ui.custom.ThemeGalleryScreen
import com.cadence.player.ui.custom.UiStore
import com.cadence.player.ui.components.rememberArtColor
import com.cadence.player.ui.visualizer.VisualizerScreen
import com.cadence.player.ui.screens.SearchScreen
import com.cadence.player.ui.screens.SettingsScreen
import com.cadence.player.ui.screens.SmartListScreen
import com.cadence.player.ui.sheets.AddToPlaylistSheet
import com.cadence.player.ui.sheets.SleepTimerSheet
import com.cadence.player.ui.sheets.SongMenuSheet
import com.cadence.player.ui.sheets.SpeedSheet
import com.cadence.player.ui.theme.CadenceColors
import com.cadence.player.ui.theme.CadenceTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Composable
fun CadenceRoot(vm: MusicViewModel, openPlayerRequest: MutableStateFlow<Boolean>) {
    val ui by UiStore.config.collectAsStateWithLifecycle()
    val theme = ui.theme
    val context0 = LocalContext.current
    val currentSong = vm.currentSong.collectAsStateWithLifecycle().value
    val artAccent = rememberArtColor(currentSong?.art, theme.accentSource == AccentSource.ARTWORK)
    val wallpaperAccent = remember(theme.accentSource) {
        if (theme.accentSource == AccentSource.WALLPAPER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            androidx.compose.material3.dynamicDarkColorScheme(context0).primary
        } else {
            null
        }
    }
    val targetAccent = when (theme.accentSource) {
        AccentSource.FIXED -> Color(theme.accent)
        AccentSource.ARTWORK -> artAccent?.let { art ->
            // Bright enough to read on a dark screen, whatever the cover looks like.
            var c = androidx.compose.ui.graphics.lerp(art, Color.White, 0.25f)
            while (c.luminance() < 0.38f) c = androidx.compose.ui.graphics.lerp(c, Color.White, 0.15f)
            c
        } ?: Color(theme.accent)
        AccentSource.WALLPAPER -> wallpaperAccent ?: Color(theme.accent)
    }
    LaunchedEffect(theme.backdrop, theme.style) { CadenceColors.applyStyle(theme.style, theme.backdrop == Backdrop.AMOLED) }
    val accent by animateColorAsState(targetAccent, tween(600), label = "accent")
    androidx.compose.runtime.CompositionLocalProvider(com.cadence.player.ui.theme.LocalUiStyle provides theme.style) {
    CadenceTheme(accent = accent) {
        val context = LocalContext.current
        var hasPermission by remember { mutableStateOf(hasAudioPermission(context)) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { hasPermission = hasAudioPermission(context) }
        LaunchedEffect(hasPermission) { if (hasPermission) vm.onPermissionGranted() }

        val styleBrush = com.cadence.player.ui.theme.styleBackground(theme.style)
        Box(Modifier.fillMaxSize().background(CadenceColors.Background).then(if (styleBrush != null) Modifier.background(styleBrush) else Modifier)) {
            if (theme.style == UiStyle.AFTERGLOW) {
                val night = com.cadence.player.ui.glow.Glow.Night
                com.cadence.player.ui.glow.GlowBackdrop(
                    currentSong?.art,
                    Brush.verticalGradient(0f to night.copy(alpha = 0.42f), 0.4f to night.copy(alpha = 0.72f), 0.8f to night),
                    Modifier.fillMaxSize(),
                    strength = 0.8f,
                )
            }
            if (hasPermission) {
                MainScaffold(vm, openPlayerRequest)
            } else {
                PermissionScreen(onGranted = { hasPermission = true })
            }
        }
    }
    }
}

private fun audioPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, audioPermission()) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun PermissionScreen(onGranted: () -> Unit) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    var deniedForever by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[audioPermission()] == true) {
            onGranted()
        } else {
            val activity = context.findActivity()
            deniedForever = activity != null &&
                !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, audioPermission())
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to lerp(CadenceColors.Background, accent, 0.28f),
                    0.55f to CadenceColors.Background,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(28.dp)
    ) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(112.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2A1A3A), Color(0xFF0C0B12)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(150.dp),
                )
            }
            Spacer(Modifier.height(32.dp))
            Text("Welcome to Cadence", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(
                "Your music, beautifully played. Cadence needs access to the audio files on this device to build your library. Nothing ever leaves your phone.",
                style = MaterialTheme.typography.bodyLarge,
                color = CadenceColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Button(
                onClick = {
                    if (deniedForever) {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } else {
                        val perms = buildList {
                            add(audioPermission())
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        launcher.launch(perms.toTypedArray())
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                Text(
                    if (deniedForever) "Open settings" else "Allow access to music",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (deniedForever) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Permission was denied. Enable “Music and audio” in Cadence’s app permissions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CadenceColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Heights of Afterglow's tab bar and mini player. */
private val GLOW_TABS = 72.dp
private val GLOW_MINI = 74.dp

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(vm: MusicViewModel, openPlayerRequest: MutableStateFlow<Boolean>) {
    val navigator = remember { Navigator(UiStore.config.value.tabs.firstOrNull() ?: Tab.PLAYER) }
    val uiConfig by UiStore.config.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<Pair<Song, PlaylistContext?>?>(null) }
    var addToPlaylistSongs by remember { mutableStateOf<List<Song>?>(null) }
    var showSleep by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showVisualizer by rememberSaveable { mutableStateOf(false) }
    var showDecks by rememberSaveable { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    /** In Afterglow the player and library pages open on top, so "back" returns to where you were. */
    fun openTab(tab: Tab) {
        val c = UiStore.config.value
        if (c.theme.style == UiStyle.AFTERGLOW && (tab == Tab.PLAYER || tab !in c.tabs)) {
            navigator.push(Route.TabRoot(tab))
        } else {
            navigator.selectTab(tab)
        }
    }
    val wantsPlayer by openPlayerRequest.collectAsStateWithLifecycle()
    LaunchedEffect(wantsPlayer) {
        if (wantsPlayer) {
            openTab(Tab.PLAYER)
            openPlayerRequest.value = false
        }
    }

    val actions = remember(navigator) {
        UiActions(
            navigate = { route -> navigator.push(route) },
            openPlayer = { openTab(Tab.PLAYER) },
            openSongMenu = { song, ctx -> menuFor = song to ctx },
            addToPlaylist = { songs -> if (songs.isNotEmpty()) addToPlaylistSongs = songs },
            showMessage = { msg ->
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(msg)
                }
            },
            selectTab = { openTab(it) },
            openSleepTimer = { showSleep = true },
            openSpeed = { showSpeed = true },
            openVisualizer = { showVisualizer = true },
            openDecks = { showDecks = true },
            openMore = { showMore = true },
        )
    }
    fun choose(item: MoreItem) {
        when (item) {
            MoreItem.SETTINGS -> navigator.push(Route.Settings)
            MoreItem.DJ -> navigator.push(Route.Dj)
            MoreItem.DECKS -> showDecks = true
            MoreItem.CUSTOMIZE -> {
                openTab(Tab.PLAYER)
                UiStore.setEditing(true)
            }
            MoreItem.THEMES -> navigator.push(Route.Themes)
            MoreItem.VISUALIZER -> showVisualizer = true
            MoreItem.EQUALIZER -> navigator.push(Route.Equalizer)
            MoreItem.LYRICS -> navigator.push(Route.Lyrics)
            MoreItem.AUTO_MIX -> navigator.push(Route.AutoMix)
            MoreItem.MIXES -> navigator.push(Route.Mixes)
            MoreItem.SLEEP -> showSleep = true
            MoreItem.SPEED -> showSpeed = true
            MoreItem.RESCAN -> {
                vm.refreshLibrary()
                actions.showMessage("Rescanning your music…")
            }
        }
    }
    LaunchedEffect(actions) {
        if (com.cadence.player.CrashLog.takeNew()) {
            actions.showMessage("Cadence closed unexpectedly last time. You can share the details from Settings.")
        }
        com.cadence.player.playback.PlaybackNotices.messages.collect { actions.showMessage(it) }
    }

    BackHandler(enabled = navigator.canGoBack && !showVisualizer && !showDecks) { navigator.back() }

    androidx.compose.runtime.CompositionLocalProvider(LocalActions provides actions) {
        val glow = uiConfig.theme.style == UiStyle.AFTERGLOW
        val onPlayer = navigator.current == Route.TabRoot(Tab.PLAYER)
        val song = vm.currentSong.collectAsStateWithLifecycle().value
        val radio = vm.currentRadio.collectAsStateWithLifecycle().value
        val mini = glow && (song != null || radio != null)
        val barHeight = GLOW_TABS + if (mini) GLOW_MINI else 0.dp
        SharedTransitionLayout(Modifier.fillMaxSize()) {
        androidx.compose.runtime.CompositionLocalProvider(com.cadence.player.ui.glow.LocalCoverMotion provides if (glow) this else null) {
        // Under the full-screen decks or visualizer this page is out of sight, so screen readers skip it too.
        Box(Modifier.fillMaxSize().then(if (showDecks || showVisualizer) Modifier.clearAndSetSemantics { } else Modifier)) {
            Column(Modifier.fillMaxSize()) {
                val stateHolder = rememberSaveableStateHolder()
                Box(Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = navigator.current,
                        transitionSpec = {
                            val player = Route.TabRoot(Tab.PLAYER)
                            if (glow && targetState == player) {
                                (fadeIn(tween(260)) + slideInVertically(tween(320)) { it / 5 }) togetherWith fadeOut(tween(220))
                            } else if (glow && initialState == player) {
                                fadeIn(tween(260)) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(300)) { it / 5 })
                            } else if (targetState is Route.TabRoot && initialState is Route.TabRoot) {
                                fadeIn(tween(160)) togetherWith fadeOut(tween(90))
                            } else {
                                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 12 }) togetherWith
                                    fadeOut(tween(120))
                            }
                        },
                        label = "nav",
                    ) { route ->
                        // Afterglow's bars float over the page, so every page but the player keeps clear of them.
                        val room = if (glow && route != Route.TabRoot(Tab.PLAYER)) Modifier.navigationBarsPadding().padding(bottom = barHeight) else Modifier
                        val pushed = glow && route is Route.TabRoot && route.tab != Tab.PLAYER && navigator.stack.firstOrNull() != route
                        androidx.compose.runtime.CompositionLocalProvider(com.cadence.player.ui.glow.LocalCoverScope provides this) {
                            Column(Modifier.fillMaxSize().then(room)) {
                                if (pushed) {
                                    com.cadence.player.ui.components.DetailTopBar((route as Route.TabRoot).tab.label, showTitle = true, onBack = { navigator.back() })
                                }
                                Box(Modifier.weight(1f).then(if (pushed) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
                                    stateHolder.SaveableStateProvider(route.toString()) {
                                        RouteContent(route, vm, onBack = { navigator.back() })
                                    }
                                }
                            }
                        }
                    }
                }
                if (!glow) BottomTabs(tabs = uiConfig.tabs, selected = navigator.tab, onSelect = { navigator.selectTab(it) }, onMore = { choose(it) })
            }
            if (glow) {
                Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
                    AnimatedVisibility(mini && !onPlayer, enter = fadeIn(tween(200, delayMillis = 80)), exit = fadeOut(tween(160))) {
                        androidx.compose.runtime.CompositionLocalProvider(com.cadence.player.ui.glow.LocalCoverScope provides this) {
                            com.cadence.player.ui.glow.MiniPlayer(vm, onOpen = { openTab(Tab.PLAYER) }, modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                    AnimatedVisibility(
                        !onPlayer,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 2 },
                        exit = fadeOut(tween(140)) + slideOutVertically(tween(220)) { it / 2 },
                    ) {
                        GlowTabs(uiConfig.tabs, navigator.tab, onSelect = { if (it == Tab.PLAYER) openTab(it) else navigator.selectTab(it) }, onMore = if (Tab.HOME in uiConfig.tabs) null else ({ showMore = true }))
                    }
                }
            }

            SnackbarHost(
                snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (glow && onPlayer) 92.dp else if (glow) barHeight + 4.dp else 76.dp),
            ) { data ->
                Snackbar(
                    data,
                    shape = RoundedCornerShape(12.dp),
                    containerColor = CadenceColors.SurfaceHighest,
                    contentColor = CadenceColors.TextPrimary,
                    actionColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        }
        }

        AnimatedVisibility(visible = showVisualizer, enter = fadeIn(tween(400)), exit = fadeOut(tween(300))) {
            VisualizerScreen(vm, onClose = { showVisualizer = false })
        }
        if (showDecks) {
            com.cadence.player.ui.dj.DjDeckScreen(vm, onClose = { showDecks = false })
        }

        menuFor?.let { (song, ctx) ->
            SongMenuSheet(vm, song, ctx, onDismiss = { menuFor = null })
        }
        addToPlaylistSongs?.let { songs ->
            AddToPlaylistSheet(vm, songs, onDismiss = { addToPlaylistSongs = null })
        }
        if (showSleep) SleepTimerSheet(vm, onDismiss = { showSleep = false })
        if (showSpeed) SpeedSheet(vm, onDismiss = { showSpeed = false })
        if (showMore) {
            com.cadence.player.ui.sheets.CadenceSheet(onDismiss = { showMore = false }) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                    MoreItem.entries.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth().clickable { showMore = false; choose(item) }.padding(horizontal = 24.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(item.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(23.dp))
                            Spacer(Modifier.width(18.dp))
                            Text(item.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteContent(route: Route, vm: MusicViewModel, onBack: () -> Unit) {
    when (route) {
        is Route.TabRoot -> when (route.tab) {
            Tab.HOME -> HomeDashboard(vm)
            Tab.QUEUE -> QueueScreen(vm)
            Tab.PLAYER -> PlayerScreen(vm, onClose = onBack)
            Tab.LIBRARY -> com.cadence.player.ui.glow.GlowLibrary(vm)
            Tab.DJ -> DjScreen(vm, onBack)
            Tab.FOLDERS -> FoldersScreen(vm)
            Tab.ALBUMS -> AlbumsScreen(vm)
            Tab.ARTISTS -> ArtistsScreen(vm)
            Tab.GENRES -> GenresScreen(vm)
            Tab.PLAYLISTS -> PlaylistsScreen(vm)
            Tab.RADIO -> RadioScreen(vm)
            Tab.SEARCH -> SearchScreen(vm)
        }
        is Route.AlbumDetail -> AlbumScreen(vm, route.albumId, onBack)
        is Route.ArtistDetail -> ArtistScreen(vm, route.name, onBack)
        is Route.GenreDetail -> GenreScreen(vm, route.name, onBack)
        is Route.FolderDetail -> FolderScreen(vm, route.path, onBack)
        is Route.PlaylistDetail -> PlaylistScreen(vm, route.id, onBack)
        is Route.SmartDetail -> SmartListScreen(vm, route.list, onBack)
        Route.Equalizer -> EqualizerScreen(vm, onBack)
        Route.Settings -> SettingsScreen(vm, onBack)
        Route.Dj -> DjScreen(vm, onBack)
        Route.Themes -> ThemeGalleryScreen(vm, onBack)
        Route.Lyrics -> com.cadence.player.ui.extras.LyricsScreen(vm, onBack)
        Route.AutoMix -> com.cadence.player.ui.dj.AutoMixScreen(vm, onBack)
        Route.Mixes -> com.cadence.player.ui.extras.MixesScreen(vm, onBack)
        is Route.EditSong -> com.cadence.player.ui.extras.EditSongScreen(vm, route.id, onBack)
    }
}

private enum class MoreItem(val label: String, val icon: ImageVector) {
    DECKS("DJ decks", LineIcons.Dj),
    DJ("Auto DJ", LineIcons.Equalizer),
    AUTO_MIX("Auto mix", LineIcons.Shuffle),
    MIXES("My mixes", LineIcons.Record),
    LYRICS("Lyrics", LineIcons.Lyrics),
    CUSTOMIZE("Customize player", LineIcons.Edit),
    THEMES("Themes & layout", LineIcons.Palette),
    VISUALIZER("Visualizer", LineIcons.Visualizer),
    EQUALIZER("Equalizer", LineIcons.Equalizer),
    SLEEP("Sleep timer", LineIcons.Sleep),
    SPEED("Playback speed", Icons.Rounded.Speed),
    RESCAN("Rescan library", Icons.Rounded.Refresh),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

/** Minimal tab bar: thin icons, a hairline on top and a short line under the selected tab. */
@Composable
private fun BottomTabs(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, onMore: (MoreItem) -> Unit) {
    var moreOpen by remember { mutableStateOf(false) }
    val uiStyle = com.cadence.player.ui.theme.LocalUiStyle.current
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val glass = uiStyle == com.cadence.player.ui.theme.UiStyle.GLASS
    val container = when (uiStyle) {
        com.cadence.player.ui.theme.UiStyle.SOLID -> Modifier.background(Color(0xFF111111))
        com.cadence.player.ui.theme.UiStyle.HIFI -> Modifier.background(Color(0xFF0E0E0E))
        com.cadence.player.ui.theme.UiStyle.GLASS -> Modifier
        else -> Modifier.background(CadenceColors.Background)
    }
    Column(Modifier.fillMaxWidth().then(container).then(if (glass) Modifier.navigationBarsPadding() else Modifier)) {
        if (!glass && uiStyle != com.cadence.player.ui.theme.UiStyle.SOLID) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(if (uiStyle == com.cadence.player.ui.theme.UiStyle.HIFI) Color(0xFF262626) else Color(0xFF1F1F1F)))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (glass) {
                        Modifier
                            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                            .clip(RoundedCornerShape(31.dp))
                            .background(Color(0xFF2A1838).copy(alpha = 0.92f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(31.dp))
                    } else {
                        Modifier.navigationBarsPadding()
                    }
                )
                .height(if (glass) 60.dp else 62.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (uiStyle == com.cadence.player.ui.theme.UiStyle.HIFI) 4.dp else 0.dp),
        ) {
            tabs.forEach { tab ->
                val isSelected = tab == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    TabGlyph(tab, isSelected, uiStyle, accent, onAccent)
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { moreOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(LineIcons.MoreVertical, contentDescription = "More", tint = Color(0xFF8A8A8A), modifier = Modifier.size(23.dp))
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    MoreItem.entries.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.label) },
                            leadingIcon = { Icon(item.icon, null) },
                            onClick = {
                                moreOpen = false
                                onMore(item)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Afterglow's tab bar: a few big tabs that say what they are. */
@Composable
private fun GlowTabs(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, onMore: (() -> Unit)?) {
    val accent = MaterialTheme.colorScheme.primary
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val labels = tabs.size + (if (onMore != null) 1 else 0) <= 6
    Row(Modifier.fillMaxWidth().height(GLOW_TABS).padding(horizontal = 6.dp)) {
        @Composable
        fun item(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
            val tint by animateColorAsState(if (on) Color.White else com.cadence.player.ui.glow.Glow.Quiet, label = "tab")
            val pill by animateColorAsState(if (on) accent.copy(alpha = 0.26f) else Color.Transparent, label = "pill")
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.height(32.dp).width(if (labels) 56.dp else 40.dp).clip(CircleShape).background(pill), contentAlignment = Alignment.Center) {
                    Icon(icon, if (labels) null else label, tint = if (on) lerp(accent, Color.White, 0.3f) else tint, modifier = Modifier.size(22.dp))
                }
                if (labels) Text(label, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp), color = tint, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
        tabs.forEach { tab -> item(tab.icon, tab.label, tab == selected) { onSelect(tab) } }
        if (onMore != null) item(LineIcons.MoreHorizontal, "More", false, onMore)
    }
}

/** One tab icon in the current style. */
@Composable
private fun TabGlyph(tab: Tab, selected: Boolean, uiStyle: com.cadence.player.ui.theme.UiStyle, accent: Color, onAccent: Color) {
    val idle = Color(0xFF6E6E6E)
    when (uiStyle) {
        com.cadence.player.ui.theme.UiStyle.AFTERGLOW, com.cadence.player.ui.theme.UiStyle.MINIMAL -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val tint by animateColorAsState(if (selected) CadenceColors.TextPrimary else idle, label = "tabTint")
            Icon(tab.icon, contentDescription = tab.label, tint = tint, modifier = Modifier.size(23.dp))
            Spacer(Modifier.height(6.dp))
            Box(Modifier.width(14.dp).height(1.5.dp).background(if (selected) CadenceColors.TextPrimary else Color.Transparent))
        }
        com.cadence.player.ui.theme.UiStyle.NEON -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(tab.icon, contentDescription = tab.label, tint = if (selected) accent else idle, modifier = Modifier.size(23.dp))
            Spacer(Modifier.height(5.dp))
            Box(
                Modifier.size(4.dp)
                    .then(if (selected) Modifier.circleGlow(accent, 3f, 0.7f) else Modifier)
                    .clip(CircleShape).background(if (selected) accent else Color.Transparent),
            )
        }
        com.cadence.player.ui.theme.UiStyle.SOLID -> Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon, contentDescription = tab.label, tint = if (selected) onAccent else Color(0xFF9A9A9A), modifier = Modifier.size(22.dp)) }
        com.cadence.player.ui.theme.UiStyle.GLASS -> Box(
            Modifier.size(38.dp).clip(CircleShape).background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon, contentDescription = tab.label, tint = if (selected) Color.White else Color.White.copy(alpha = 0.6f), modifier = Modifier.size(21.dp)) }
        com.cadence.player.ui.theme.UiStyle.HIFI -> Column(
            Modifier.fillMaxWidth().height(50.dp).hifiKey(pressedIn = selected, radius = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val amber = Color(0xFFFFB020)
            Box(
                Modifier.width(10.dp).height(3.dp)
                    .then(if (selected) Modifier.circleGlow(amber, 3f, 0.6f) else Modifier)
                    .clip(RoundedCornerShape(2.dp)).background(if (selected) amber else Color(0xFF3A3A3A)),
            )
            Spacer(Modifier.height(4.dp))
            Icon(tab.icon, contentDescription = tab.label, tint = if (selected) Color(0xFFEDEDED) else Color(0xFF8A8A8A), modifier = Modifier.size(20.dp))
        }
    }
}
