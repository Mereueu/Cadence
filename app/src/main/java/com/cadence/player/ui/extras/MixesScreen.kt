package com.cadence.player.ui.extras

import android.content.Intent
import android.text.format.DateUtils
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.MusicViewModel
import com.cadence.player.data.Mix
import com.cadence.player.data.MixStore
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.components.ConfirmDialog
import com.cadence.player.ui.components.DetailTopBar
import com.cadence.player.ui.components.EmptyState
import com.cadence.player.ui.components.MinimalButton
import com.cadence.player.ui.components.formatDuration
import com.cadence.player.ui.theme.CadenceColors
import com.cadence.player.ui.theme.LineIcons

/** The mixes recorded on the DJ decks, each with the songs that are in it. */
@Composable
fun MixesScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val mixes by MixStore.mixes.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val context = LocalContext.current
    var deleting by remember { mutableStateOf<Mix?>(null) }

    fun share(m: Mix) {
        val uri = if (m.uri.scheme == "file") androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", java.io.File(m.uri.path!!)) else m.uri
        val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, m.name)
            .putExtra(Intent.EXTRA_TEXT, m.trackList()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(send, "Share ${m.name}")) }
    }

    Column(Modifier.fillMaxSize()) {
        DetailTopBar("My mixes", showTitle = true, onBack = onBack)
        if (mixes.isEmpty()) {
            Box(Modifier.fillMaxSize()) {
                EmptyState(LineIcons.Dj, "No mixes yet", "Open the DJ decks and press REC. Your mix is saved here with its track list.", action = "Open the decks", onAction = { actions.openDecks() })
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(mixes, key = { it.uri.toString() }) { m ->
                var open by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(CadenceColors.SurfaceHigh).clickable { open = !open }.padding(18.dp)) {
                    Text(m.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${formatDuration(m.durationMs)}, ${DateUtils.getRelativeTimeSpanString(m.createdAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                        style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    val shown = if (open) m.tracks else m.tracks.take(3)
                    shown.forEach { t ->
                        Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(formatDuration(t.atMs), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            Text("${t.artist}: ${t.title}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (!open && m.tracks.size > 3) Text("and ${m.tracks.size - 3} more", style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MinimalButton("Play", null, { vm.playMix(m); actions.openPlayer() }, Modifier.weight(1f), primary = true)
                        MinimalButton("Share", null, { share(m) }, Modifier.weight(1f))
                        MinimalButton("Delete", null, { deleting = m }, Modifier.weight(1f))
                    }
                }
            }
            item {
                Text("Saved in your phone's Music folder, under Cadence mixes.", style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(8.dp))
            }
        }
    }
    deleting?.let { m ->
        ConfirmDialog(
            title = "Delete ${m.name}?",
            message = "The recording is removed from your phone. This can't be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                actions.showMessage(if (MixStore.delete(context, m)) "Mix deleted" else "Android didn't allow deleting this file. You can delete it in your files app")
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}
