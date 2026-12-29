package com.cadence.player.ui.extras

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.cadence.player.MusicViewModel
import com.cadence.player.tags.SongTags
import com.cadence.player.tags.TagIo
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.components.ArtImage
import com.cadence.player.ui.components.DetailTopBar
import com.cadence.player.ui.components.MinimalButton
import com.cadence.player.ui.theme.CadenceColors
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Corrects a song's title, artist, album and so on, and its cover. The change goes into the file itself. */
@Composable
fun EditSongScreen(vm: MusicViewModel, songId: Long, onBack: () -> Unit) {
    val song = remember(songId) { vm.songById(songId) }
    val context = LocalContext.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var tags by remember { mutableStateOf<SongTags?>(null) }
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(songId) {
        if (song == null) return@LaunchedEffect
        val read = withContext(Dispatchers.IO) { TagIo.read(context, song) } ?: SongTags()
        tags = read.copy(title = read.title.ifEmpty { song.title }, artist = read.artist.ifEmpty { song.artist.takeUnless { it.startsWith("Unknown") }.orEmpty() })
    }

    fun write() {
        val s = song ?: return
        val t = tags ?: return
        saving = true
        scope.launch {
            val problem = vm.saveTags(s, t, cover)
            saving = false
            if (problem == null) {
                actions.showMessage("Saved")
                onBack()
            } else {
                actions.showMessage("Couldn't save: $problem. The song is unchanged")
            }
        }
    }

    // Android asks the user before an app may change a music file.
    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { if (it.resultCode == Activity.RESULT_OK) write() }
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) write() else actions.showMessage("Cadence needs permission to change music files")
    }
    fun save() {
        val s = song ?: return
        val allowed = context.checkUriPermission(s.uri, Process.myPid(), Process.myUid(), android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        when {
            allowed -> write()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                approve.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(context.contentResolver, listOf(s.uri)).intentSender).build())
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> try {
                context.contentResolver.openFileDescriptor(s.uri, "rw")?.close()
                write()
            } catch (e: SecurityException) {
                (e as? RecoverableSecurityException)?.let { approve.launch(IntentSenderRequest.Builder(it.userAction.actionIntent.intentSender).build()) }
            }
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED -> write()
            else -> storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val b = withContext(Dispatchers.IO) { runCatching { loadCover(context, uri) }.getOrNull() }
            if (b == null) actions.showMessage("That picture can't be opened") else {
                preview = b
                cover = withContext(Dispatchers.Default) { ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        DetailTopBar("Edit song info", showTitle = true, onBack = onBack)
        val t = tags
        if (song == null || t == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(18.dp)
                Box(Modifier.size(112.dp).clip(shape).clickable { pick.launch("image/*") }) {
                    val p = preview
                    if (p != null) Image(p.asImageBitmap(), "New cover", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else ArtImage(song.art, Modifier.fillMaxSize(), shape, iconSize = 36.dp)
                }
                Spacer(Modifier.width(18.dp))
                MinimalButton("Change cover", null, { pick.launch("image/*") })
            }
            Field("Title", t.title) { tags = t.copy(title = it) }
            Field("Artist", t.artist) { tags = t.copy(artist = it) }
            Field("Album", t.album) { tags = t.copy(album = it) }
            Field("Album artist", t.albumArtist) { tags = t.copy(albumArtist = it) }
            Field("Genre", t.genre) { tags = t.copy(genre = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("Year", t.year, Modifier.weight(1f), number = true) { tags = t.copy(year = it.filter(Char::isDigit).take(4)) }
                Field("Track number", t.track, Modifier.weight(1f), number = true, last = true) { tags = t.copy(track = it.filter(Char::isDigit).take(4)) }
            }
            if (!remember(songId) { TagIo.canWrite(context, song) }) {
                Text("This kind of file can't be changed by Cadence.", style = MaterialTheme.typography.bodyMedium, color = CadenceColors.TextSecondary)
            } else {
                MinimalButton(if (saving) "Saving…" else "Save", null, { if (!saving && t.title.isNotBlank()) save() }, Modifier.fillMaxWidth(), primary = true)
                Text("This changes the music file, so other apps see it too. Cadence works on a copy first and checks it before replacing the original.", style = MaterialTheme.typography.bodySmall, color = CadenceColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = false, last: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
        ),
        modifier = modifier,
    )
}

/** Opens a picture at a size that suits a cover: at most 1000 pixels, cut to a square. */
private fun loadCover(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val small = minOf(bounds.outWidth, bounds.outHeight)
    if (small <= 0) return null
    val o = BitmapFactory.Options().apply { inSampleSize = 1; while (small / (inSampleSize * 2) >= 1000) inSampleSize *= 2 }
    val b = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
    val side = minOf(b.width, b.height)
    val square = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
    return if (side > 1000) Bitmap.createScaledBitmap(square, 1000, 1000, true) else square
}
