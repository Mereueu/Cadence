package com.cadence.player.ui.glow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.MusicViewModel
import com.cadence.player.data.Song
import com.cadence.player.modes.ListeningMode
import com.cadence.player.modes.ModeEngine
import com.cadence.player.playback.ArtRequest
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.Route
import com.cadence.player.ui.SmartList
import com.cadence.player.ui.Tab
import com.cadence.player.ui.components.ArtImage
import com.cadence.player.ui.components.songCount
import com.cadence.player.ui.custom.BlockSize
import com.cadence.player.ui.custom.UiStore
import com.cadence.player.ui.custom.WidgetType
import com.cadence.player.ui.theme.LineIcons
import java.util.Calendar

/** Home in the Afterglow look. It shows the same widgets, in the same order, as the user has set up. */
@Composable
fun GlowHome(vm: MusicViewModel) {
    val actions = LocalActions.current
    val ui by UiStore.config.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val playCounts by vm.playCounts.collectAsStateWithLifecycle()
    val mode by ModeEngine.mode.collectAsStateWithLifecycle()
    val current = vm.currentSong.collectAsStateWithLifecycle().value

    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val part = when (hour) { in 5..11 -> "morning"; in 12..17 -> "afternoon"; in 18..22 -> "evening"; else -> "night" }
    // The songs played most, topped up with favourites, or with anything at all in a new library.
    val mix = remember(library, playCounts, favorites) {
        val known = playCounts.entries.sortedByDescending { it.value }.take(40).map { it.key } + favorites.take(20)
        known.distinct().mapNotNull { library.byId[it] }.let { if (it.size >= 5) it to true else library.songs.take(60) to false }
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Good $part", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Glow.Panel).clickable(onClick = actions.openMore),
                    contentAlignment = Alignment.Center,
                ) { Icon(LineIcons.Sliders, "Menu and settings", tint = Color.White, modifier = Modifier.size(22.dp)) }
            }
        }
        // A widget with nothing in it yet takes no room.
        val shown = ui.home.filter { w ->
            w.visible && when (w.type) {
                WidgetType.NOW_PLAYING -> mix.first.isNotEmpty()
                WidgetType.RECENT -> recent.any { it in library.byId }
                WidgetType.FAVORITES -> favorites.any { it in library.byId }
                WidgetType.MOST_PLAYED -> playCounts.keys.any { it in library.byId }
                WidgetType.NEW_ALBUMS -> library.albums.isNotEmpty()
                else -> true
            }
        }
        items(shown, key = { it.type.name }) { w ->
            when (w.type) {
                WidgetType.NOW_PLAYING -> if (mix.first.isNotEmpty()) {
                    val cover = mix.first.firstOrNull { it.id != current?.id } ?: mix.first.first()
                    MixCard(
                        title = "Your $part mix",
                        detail = if (mix.second) "${songCount(mix.first.size)} you play a lot" else "${songCount(mix.first.size)} from your library",
                        art = cover.art,
                    ) {
                        vm.shuffle(mix.first, "Your $part mix")
                    }
                }
                WidgetType.MODES -> Modes(mode) { vm.toggleMode(it) }
                WidgetType.SHORTCUTS -> Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Shortcut(LineIcons.Shuffle, "Shuffle all", Modifier.weight(1f)) { vm.shuffle(library.songs, "All songs") }
                    Shortcut(LineIcons.Dj, "DJ decks", Modifier.weight(1f)) { actions.openDecks() }
                    Shortcut(LineIcons.Radio, "Radio", Modifier.weight(1f)) { actions.selectTab(Tab.RADIO) }
                }
                WidgetType.RECENT -> Songs("Jump back in", recent.mapNotNull { library.byId[it] }.take(20), w.size, { actions.navigate(Route.SmartDetail(SmartList.RECENTLY_PLAYED)) }) { l, i -> vm.play(l, i, "Recently played") }
                WidgetType.FAVORITES -> Songs("Favorites", favorites.mapNotNull { library.byId[it] }.take(20), w.size, { actions.navigate(Route.SmartDetail(SmartList.FAVORITES)) }) { l, i -> vm.play(l, i, "Favorites") }
                WidgetType.MOST_PLAYED -> Songs(
                    "On repeat",
                    remember(library, playCounts) { playCounts.entries.sortedByDescending { it.value }.mapNotNull { library.byId[it.key] }.take(20) },
                    w.size,
                    { actions.navigate(Route.SmartDetail(SmartList.MOST_PLAYED)) },
                ) { l, i -> vm.play(l, i, "Most played") }
                WidgetType.NEW_ALBUMS -> {
                    val albums = remember(library) { library.albums.sortedByDescending { a -> a.songs.maxOf { it.dateAdded } }.take(16) }
                    if (albums.isNotEmpty()) Column {
                        Heading("New in your library") { actions.navigate(Route.SmartDetail(SmartList.RECENTLY_ADDED)) }
                        val side = (126 * w.size.scale).dp
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(albums, key = { it.id }) { a -> Cover(a.art, a.title, a.artist, side) { actions.navigate(Route.AlbumDetail(a.id)) } }
                        }
                    }
                }
                WidgetType.STATS -> Text(
                    "${songCount(library.songs.size)}, ${library.albums.size} albums, ${library.artists.size} artists",
                    style = MaterialTheme.typography.bodySmall,
                    color = Glow.Quiet,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        item(key = "edit") {
            Text(
                "Change this page",
                style = MaterialTheme.typography.labelLarge,
                color = Glow.Soft,
                modifier = Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp)).clickable { UiStore.setEditingHome(true) }.padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun MixCard(title: String, detail: String, art: ArtRequest?, onPlay: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(196.dp).clip(RoundedCornerShape(26.dp)).clickable(onClick = onPlay),
    ) {
        ArtImage(art, Modifier.fillMaxSize(), RoundedCornerShape(0.dp), iconSize = 64.dp)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.10f), 0.45f to Color.Black.copy(alpha = 0.22f), 1f to Glow.Night.copy(alpha = 0.86f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = Glow.Soft)
            }
            Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(LineIcons.PlayFilled, "Play $title", tint = Glow.Night, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun Modes(current: ListeningMode?, onPick: (ListeningMode) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ListeningMode.entries, key = { it.name }) { m ->
            val on = m == current
            Row(
                Modifier.height(44.dp).clip(CircleShape).background(if (on) Color.White else Glow.Panel).clickable { onPick(m) }.padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(m.icon, null, tint = if (on) Glow.Night else Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(m.label, style = MaterialTheme.typography.labelLarge, color = if (on) Glow.Night else Color.White)
            }
        }
    }
}

@Composable
private fun Shortcut(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(72.dp).clip(RoundedCornerShape(20.dp)).background(Glow.Panel).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun Heading(text: String, onSeeAll: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (onSeeAll != null) {
            Text(
                "See all",
                style = MaterialTheme.typography.labelMedium,
                color = Glow.Soft,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onSeeAll).padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Cover(art: ArtRequest?, title: String, subtitle: String, side: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Column(Modifier.width(side).clickable(interactionSource = null, indication = null, onClick = onClick)) {
        ArtImage(art, Modifier.size(side), RoundedCornerShape(18.dp), iconSize = 34.dp)
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Glow.Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Songs(title: String, songs: List<Song>, size: BlockSize, onSeeAll: () -> Unit, onPlay: (List<Song>, Int) -> Unit) {
    if (songs.isEmpty()) return
    Column {
        Heading(title, onSeeAll)
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(songs, key = { _, s -> s.id }) { i, s -> Cover(s.art, s.title, s.artist, (126 * size.scale).dp) { onPlay(songs, i) } }
        }
    }
}

/** Everything in the library behind one tab. */
@Composable
fun GlowLibrary(vm: MusicViewModel) {
    val actions = LocalActions.current
    val library by vm.library.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val state by vm.player.state.collectAsStateWithLifecycle()
    val mixes by com.cadence.player.data.MixStore.mixes.collectAsStateWithLifecycle()
    fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
    val rows = listOf(
        Entry(LineIcons.NowPlaying, "All songs", songCount(library.songs.size)) { actions.navigate(Route.SmartDetail(SmartList.ALL_SONGS)) },
        Entry(LineIcons.Playlists, "Playlists", count(playlists.size, "playlist", "playlists")) { actions.selectTab(Tab.PLAYLISTS) },
        Entry(LineIcons.Heart, "Favorites", songCount(favorites.size)) { actions.navigate(Route.SmartDetail(SmartList.FAVORITES)) },
        Entry(LineIcons.Album, "Albums", count(library.albums.size, "album", "albums")) { actions.selectTab(Tab.ALBUMS) },
        Entry(LineIcons.Artist, "Artists", count(library.artists.size, "artist", "artists")) { actions.selectTab(Tab.ARTISTS) },
        Entry(LineIcons.Folder, "Folders", count(library.folders.size, "folder", "folders")) { actions.selectTab(Tab.FOLDERS) },
        Entry(LineIcons.Genre, "Genres", count(library.genres.size, "genre", "genres")) { actions.selectTab(Tab.GENRES) },
        Entry(LineIcons.Radio, "Radio", "DI.fm, SomaFM and stations worldwide") { actions.selectTab(Tab.RADIO) },
        Entry(LineIcons.Dj, "Auto mix", "Your songs in the best order, mixed") { actions.navigate(Route.AutoMix) },
        Entry(LineIcons.Record, "My mixes", if (mixes.isEmpty()) "Recorded on the DJ decks" else count(mixes.size, "mix", "mixes")) { actions.navigate(Route.Mixes) },
        Entry(LineIcons.Queue, "Queue", songCount(state.queue.size)) { actions.selectTab(Tab.QUEUE) },
    )
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
        item {
            Text("Library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 20.dp, bottom = 14.dp, top = 4.dp))
        }
        items(rows, key = { it.title }) { r ->
            Row(
                Modifier.fillMaxWidth().clickable(onClick = r.open).padding(horizontal = 20.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(50.dp).clip(RoundedCornerShape(16.dp)).background(Glow.Panel), contentAlignment = Alignment.Center) {
                    Icon(r.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = androidx.compose.ui.unit.TextUnit(17f, androidx.compose.ui.unit.TextUnitType.Sp)))
                    Text(r.detail, style = MaterialTheme.typography.bodySmall, color = Glow.Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private class Entry(val icon: ImageVector, val title: String, val detail: String, val open: () -> Unit)
