package com.cadence.player.ui.dj

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.AutoMix
import com.cadence.player.MusicViewModel
import com.cadence.player.data.Song
import com.cadence.player.playback.AutoDj
import com.cadence.player.playback.MixShape
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.Route
import com.cadence.player.ui.components.ArtImage
import com.cadence.player.ui.components.DetailTopBar
import com.cadence.player.ui.components.MinimalButton
import com.cadence.player.ui.components.NameDialog
import com.cadence.player.ui.components.formatLongDuration
import com.cadence.player.ui.components.matchesQuery
import com.cadence.player.ui.components.songCount
import com.cadence.player.ui.sheets.SearchField
import com.cadence.player.ui.theme.CadenceColors

/** Pick songs, and Cadence finds the best order and mixes them into each other. */
@Composable
fun AutoMixScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val mix by vm.autoMix.collectAsStateWithLifecycle()
    val progress by vm.autoMixProgress.collectAsStateWithLifecycle()
    fun back() {
        when {
            progress != null -> vm.cancelAutoMix()
            mix != null -> vm.closeAutoMix()
            else -> onBack()
        }
    }
    BackHandler(enabled = progress != null || mix != null) { back() }
    Column(Modifier.fillMaxSize()) {
        DetailTopBar(if (mix != null && progress == null) "Your mix" else "Auto mix", showTitle = true, onBack = { back() })
        val p = progress
        val m = mix
        when {
            p != null -> Listening(vm, p.first, p.second)
            m != null -> Result(vm, m)
            else -> Picker(vm)
        }
    }
}

@Composable
private fun Chips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                color = if (on) CadenceColors.Background else CadenceColors.TextPrimary,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) CadenceColors.TextPrimary else CadenceColors.SurfaceHigh)
                    .clickable { onSelect(i) }.padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun Picker(vm: MusicViewModel) {
    val songs by vm.sortedSongs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val picked by vm.autoMixPicks.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    var query by rememberSaveable { mutableStateOf("") }
    var from by rememberSaveable { mutableStateOf("all") }

    val sources = remember(playlists, favorites) {
        buildList {
            add("all" to "All songs")
            if (favorites.isNotEmpty()) add("fav" to "Favorites")
            playlists.filter { it.songIds.isNotEmpty() }.forEach { add(it.id to it.name) }
        }
    }
    val shown = remember(songs, playlists, favorites, from, query) {
        val ids = when (from) {
            "all" -> null
            "fav" -> favorites.toSet()
            else -> playlists.firstOrNull { it.id == from }?.songIds?.toSet()
        }
        songs.filter { !it.folder.contains("Cadence mixes") && (ids == null || it.id in ids) && (query.isBlank() || it.matchesQuery(query)) }
    }
    val chosen = remember(picked) { picked.toHashSet() }
    val allShown = shown.isNotEmpty() && shown.all { it.id in chosen }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Choose the songs. Cadence listens to them, finds the best order by key, tempo and energy, and mixes them into each other.",
            style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        SearchField(query, { query = it }, "Search songs", Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Spacer(Modifier.height(6.dp))
        Chips(sources.map { it.second }, sources.indexOfFirst { it.first == from }.coerceAtLeast(0)) { from = sources[it].first }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(songCount(shown.size), style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, modifier = Modifier.weight(1f))
            if (shown.isNotEmpty() && (from != "all" || query.isNotBlank() || allShown || shown.size <= MusicViewModel.MAX_MIX)) {
                Text(
                    if (allShown) "Clear these" else "Choose all",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                        val ids = shown.map { it.id }
                        if (!vm.pickForMix(ids, !allShown)) actions.showMessage("A mix can have up to ${MusicViewModel.MAX_MIX} songs")
                    }.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.id }) { s ->
                val on = s.id in chosen
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (!vm.pickForMix(listOf(s.id), !on)) actions.showMessage("A mix can have up to ${MusicViewModel.MAX_MIX} songs")
                    }.padding(horizontal = 20.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtImage(s.art, Modifier.size(46.dp), RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(12.dp))
                    Names(s, Modifier.weight(1f))
                    Icon(
                        if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (on) "Chosen" else "Not chosen",
                        tint = if (on) MaterialTheme.colorScheme.primary else CadenceColors.TextTertiary,
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            MinimalButton(
                when (picked.size) { 0 -> "Choose at least 2 songs"; 1 -> "Choose 1 more song"; else -> "Make the mix, ${songCount(picked.size)}" },
                null,
                { if (picked.size >= 2) vm.makeAutoMix() else actions.showMessage("Choose at least 2 songs") },
                Modifier.fillMaxWidth(),
                primary = picked.size >= 2,
            )
        }
    }
}

@Composable
private fun Names(s: Song, modifier: Modifier) {
    Column(modifier) {
        Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(s.artist, style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Listening(vm: MusicViewModel, done: Int, total: Int) {
    val working by vm.analysisWorking.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (done >= total) "Finding the best order" else "Listening to your songs", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            working?.let { vm.songById(it.first)?.title } ?: " ",
            style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(20.dp))
        val part = if (done < total) working?.second ?: 0f else 0f
        LinearProgressIndicator(
            progress = { ((done + part) / total.coerceAtLeast(1)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(), trackColor = CadenceColors.SurfaceHigh,
        )
        Spacer(Modifier.height(12.dp))
        Text("$done of $total", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(20.dp))
        Text(
            "Each song only has to be listened to once. Next time it goes right away.",
            style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextTertiary, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        MinimalButton("Cancel", null, { vm.cancelAutoMix() })
    }
}

@Composable
private fun Result(vm: MusicViewModel, mix: AutoMix) {
    val actions = LocalActions.current
    var naming by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Column {
                    Text(
                        "${songCount(mix.songs.size)}, about ${formatLongDuration(mix.lengthMs)}",
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                    val rough = mix.steps.count { !it.beatMatched }
                    val text = buildString {
                        append(
                            if (rough == 0) "All songs can be beat-matched."
                            else if (rough == 1) "One change is too far apart in tempo to beat-match, so it gets an echo instead."
                            else "$rough changes are too far apart in tempo to beat-match, so they get an echo instead.",
                        )
                        if (mix.leftOut.isNotEmpty()) append(" Left out, because the file can't be read: ${mix.leftOut.joinToString { it.title }}.")
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextSecondary, modifier = Modifier.padding(horizontal = 20.dp))
                    Spacer(Modifier.height(14.dp))
                    Chips(MixShape.entries.map { it.label }, mix.shape.ordinal) { vm.reshapeAutoMix(MixShape.entries[it], mix.first) }
                    Text(
                        "${mix.shape.about}. Tap a song to start with it or take it out.",
                        style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextTertiary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            itemsIndexed(mix.songs, key = { _, s -> s.id }) { i, s ->
                Column(Modifier.animateItem()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { open = if (open == s.id) null else s.id }.padding(horizontal = 20.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextTertiary, modifier = Modifier.width(28.dp))
                        ArtImage(s.art, Modifier.size(46.dp), RoundedCornerShape(8.dp))
                        Spacer(Modifier.width(12.dp))
                        Names(s, Modifier.weight(1f))
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(mix.keys[i], style = MaterialTheme.typography.labelLarge)
                            Text("${"%.0f".format(mix.tempos[i])} BPM", style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary)
                        }
                    }
                    if (open == s.id) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MinimalButton(
                                if (mix.first == s.id) "Any first song" else "Start with this", null,
                                { vm.reshapeAutoMix(mix.shape, if (mix.first == s.id) null else s.id); open = null }, Modifier.weight(1f),
                            )
                            MinimalButton("Take out", null, {
                                if (mix.songs.size <= 2) actions.showMessage("A mix needs at least 2 songs") else vm.dropFromAutoMix(s.id)
                                open = null
                            }, Modifier.weight(1f))
                        }
                    }
                    mix.steps.getOrNull(i)?.let { Step(it) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MinimalButton("Save as playlist", null, { naming = true }, Modifier.weight(1f))
            MinimalButton("Play the mix", null, { vm.playAutoMix(); actions.navigate(Route.Dj) }, Modifier.weight(1f), primary = true)
        }
    }
    if (naming) {
        NameDialog(
            title = "Save as playlist",
            initial = "Auto mix",
            confirmLabel = "Save",
            onConfirm = { name ->
                vm.createPlaylist(name, mix.songs.map { it.id })
                actions.showMessage("Saved $name")
                naming = false
            },
            onDismiss = { naming = false },
        )
    }
}

/** What happens between two songs. */
@Composable
private fun Step(p: AutoDj.Plan) {
    val key = p.keyScore ?: 0f
    val fits = when {
        key >= 0.85f -> "Keys fit"
        key >= 0.55f -> "Keys are close"
        else -> "Keys differ, melodies kept apart"
    }
    val change = (p.speed - 1f) * 100
    val tempo = when {
        !p.beatMatched -> "echo out"
        kotlin.math.abs(change) < 0.1f -> "same tempo"
        else -> "tempo ${if (change > 0) "+" else "−"}${"%.1f".format(kotlin.math.abs(change))}%"
    }
    val good = p.beatMatched && key >= 0.55f
    Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(2.dp).height(22.dp).background(if (good) MaterialTheme.colorScheme.primary else CadenceColors.TextTertiary))
        Spacer(Modifier.width(18.dp))
        Text(
            "$fits, $tempo${if (p.bars > 0) ", ${p.bars} bars" else ""}",
            style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
