package com.cadence.player.ui.extras

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.MusicViewModel
import com.cadence.player.data.Song
import com.cadence.player.lyrics.FoundLyrics
import com.cadence.player.lyrics.Lrc
import com.cadence.player.lyrics.Lyrics
import com.cadence.player.lyrics.LyricsStore
import com.cadence.player.lyrics.OnlineResult
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.components.MinimalButton
import com.cadence.player.ui.components.SheetAction
import com.cadence.player.ui.sheets.CadenceSheet
import com.cadence.player.ui.theme.CadenceColors
import kotlinx.coroutines.launch

private const val PRIVACY = "This sends the song's title, artist, album and length to lrclib.net, a free lyrics library. Nothing else."

/** The words of the song that is playing. Timed lyrics scroll along; tap a line to go there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val song = vm.currentSong.collectAsStateWithLifecycle().value
    val online by LyricsStore.online.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<FoundLyrics?>(null) }
    var searching by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }

    suspend fun lookUp(s: Song) {
        searching = true
        message = null
        when (val r = LyricsStore.lookUp(context, s)) {
            is OnlineResult.Found -> found = r.lyrics
            OnlineResult.Instrumental -> message = "This is an instrumental, so there is nothing to sing."
            OnlineResult.None -> message = "lrclib.net has no lyrics for this song. Check that its title and artist are right; you can change them with “Edit song info”."
            OnlineResult.NoConnection -> message = "lrclib.net can't be reached right now. Check your connection and try again."
        }
        searching = false
    }

    LaunchedEffect(song?.id) {
        found = null
        message = null
        searching = true
        if (song != null) {
            found = LyricsStore.find(context, song)
            if (found == null && LyricsStore.online.value) lookUp(song)
        }
        searching = false
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && song != null) scope.launch {
            val l = LyricsStore.import(context, song, uri)
            if (l != null) { found = l; message = null } else actions.showMessage("There are no lyrics in that file")
        }
    }
    fun pickFile() = pick.launch(arrayOf("*/*"))

    // The screen stays on while you sing along.
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(song?.title ?: "Lyrics", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (song != null) Text(song.artist, style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (song != null) IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreHoriz, "Lyrics options") }
        }
        val now = found
        when {
            song == null -> Note("Play a song to see its lyrics.")
            now != null -> Lines(vm, now)
            searching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("No lyrics yet", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(message ?: "There are none in this song's file.", style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                MinimalButton("Look online", null, { scope.launch { lookUp(song) } }, primary = true)
                Spacer(Modifier.height(10.dp))
                MinimalButton("Open a lyrics file", null, { pickFile() })
                Spacer(Modifier.height(18.dp))
                Text(PRIVACY, style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, textAlign = TextAlign.Center)
            }
        }
    }

    if (menu && song != null) {
        fun shift(ms: Long) {
            val l = found?.lyrics ?: return
            val moved = Lyrics(l.lines.map { it.copy(atMs = it.atMs?.let { t -> (t + ms).coerceAtLeast(0L) }) })
            scope.launch { LyricsStore.save(context, song, Lrc.write(moved))?.let { found = it } }
        }
        CadenceSheet(onDismiss = { menu = false }) {
            if (found?.lyrics?.synced == true) {
                SheetAction(Icons.Rounded.FastRewind, "Show lines half a second earlier", { shift(-500) })
                SheetAction(Icons.Rounded.FastForward, "Show lines half a second later", { shift(500) })
            }
            SheetAction(Icons.Rounded.CloudDownload, "Look online", { menu = false; scope.launch { lookUp(song) } })
            SheetAction(Icons.Rounded.FileOpen, "Open a lyrics file", { menu = false; pickFile() })
            if (found != null) SheetAction(Icons.Rounded.Delete, "Remove saved lyrics", {
                menu = false
                scope.launch { LyricsStore.remove(context, song); found = LyricsStore.find(context, song) }
            })
            Row(
                Modifier.fillMaxWidth().clickable { LyricsStore.setOnline(context, !online) }.padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Public, null)
                Column(Modifier.weight(1f).padding(horizontal = 18.dp)) {
                    Text("Always look online", style = MaterialTheme.typography.bodyLarge)
                    Text(PRIVACY, style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary)
                }
                Switch(checked = online, onCheckedChange = { LyricsStore.setOnline(context, it) })
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = CadenceColors.TextSecondary) }
}

@Composable
private fun Lines(vm: MusicViewModel, found: FoundLyrics) {
    val lyrics = found.lyrics
    val position = vm.player.position.collectAsStateWithLifecycle()
    // A touch early, so the line is there when it is sung.
    val current by remember(lyrics) { derivedStateOf { if (lyrics.synced) lyrics.lineAt(position.value + 250) else -1 } }
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var touchedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { touchedAt = System.currentTimeMillis() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val third = with(LocalDensity.current) { (maxHeight * 0.32f).roundToPx() }
        LaunchedEffect(current, lyrics) {
            // Leave the reader alone for a few seconds after they scroll.
            if (current >= 0 && !dragged && System.currentTimeMillis() - touchedAt > 4000) list.animateScrollToItem(current)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 26.dp, end = 26.dp, top = if (lyrics.synced) with(LocalDensity.current) { third.toDp() } else 12.dp, bottom = maxHeight * 0.5f),
        ) {
            itemsIndexed(lyrics.lines) { i, line ->
                val on = i == current
                val color by animateColorAsState(
                    when { !lyrics.synced -> Color.White.copy(alpha = 0.92f); on -> Color.White; i < current -> Color.White.copy(alpha = 0.36f); else -> Color.White.copy(alpha = 0.52f) },
                    label = "line",
                )
                val at = line.atMs
                Text(
                    line.text.ifEmpty { if (lyrics.synced) "♪" else "" },
                    style = if (lyrics.synced) MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp, lineHeight = 32.sp, letterSpacing = 0.sp)
                    else MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 27.sp),
                    fontWeight = if (lyrics.synced) FontWeight.Bold else null,
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (at != null) Modifier.clickable { touchedAt = 0L; vm.player.seekTo(at) } else Modifier)
                        .padding(vertical = if (lyrics.synced) 9.dp else 2.dp),
                )
            }
            item { Text(found.source.label, style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, modifier = Modifier.padding(top = 24.dp)) }
        }
    }
}
