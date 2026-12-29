package com.cadence.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cadence.player.MainActivity
import com.cadence.player.R
import com.cadence.player.data.AppStore
import com.cadence.player.data.MediaRepository
import com.cadence.player.playback.ArtRequest
import com.cadence.player.playback.ArtworkLoader
import com.cadence.player.playback.PlaybackBridge
import com.cadence.player.playback.PlaybackService
import com.cadence.player.ui.glow.softenCover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the widget shows. Kept on disk, so it is right even when the player isn't running. */
private data class Shown(val title: String, val artist: String, val art: ArtRequest?, val playing: Boolean)

/** The Home Screen widget: cover, song and controls, with the cover's glow behind them. */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != TOGGLE && action != NEXT && action != PREVIOUS) {
            super.onReceive(context, intent)
            return
        }
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                control(app, action)
            } catch (_: Exception) {
                // The player couldn't be reached; the widget simply stays as it is.
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun control(app: Context, action: String) {
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        val ready = kotlinx.coroutines.CompletableDeferred<MediaController?>()
        future.addListener({ ready.complete(runCatching { future.get() }.getOrNull()) }, ContextCompat.getMainExecutor(app))
        val c = kotlinx.coroutines.withTimeoutOrNull(6000) { ready.await() } ?: return
        try {
            if (c.mediaItemCount == 0) {
                // The app isn't running: pick up the last queue where it stopped.
                val saved = AppStore.savedQueue() ?: return
                val lib = MediaRepository.load(app, AppStore.settings.value.minDurationSec)
                val songs = saved.ids.mapNotNull { lib.byId[it] }
                if (songs.isEmpty()) return
                val index = songs.indexOfFirst { it.id == saved.ids.getOrNull(saved.index) }
                c.setMediaItems(songs.map { it.toMediaItem() }, index.coerceAtLeast(0), if (index >= 0) saved.positionMs else 0L)
                c.prepare()
                if (action == TOGGLE) { c.play(); delay(1500); return }
            }
            when (action) {
                TOGGLE -> if (c.isPlaying) c.pause() else {
                    if (c.playbackState == Player.STATE_IDLE) c.prepare()
                    if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
                    c.play()
                }
                NEXT -> c.seekToNext()
                PREVIOUS -> c.seekToPrevious()
            }
            delay(1200) // let the player get going before the connection closes
        } finally {
            c.release()
        }
    }

    companion object {
        private const val TOGGLE = "com.cadence.player.widget.TOGGLE"
        private const val NEXT = "com.cadence.player.widget.NEXT"
        private const val PREVIOUS = "com.cadence.player.widget.PREVIOUS"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var job: Job? = null

        private fun ids(context: Context) = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, PlayerWidget::class.java))

        /** Brings every widget up to date. Cheap to call often; does nothing when there is no widget. */
        fun refresh(context: Context) {
            val app = context.applicationContext
            job?.cancel()
            job = scope.launch {
                delay(80) // a song change arrives as several events: draw once
                remember(app)
                if (ids(app).isEmpty()) return@launch
                val shown = shown(app)
                val art = shown.art?.let { withContext(Dispatchers.IO) { runCatching { ArtworkLoader.load(app, it, 300) }.getOrNull() } }
                val cover = art?.let { withContext(Dispatchers.Default) { rounded(it, 240, 44f) } }
                val glow = art?.let { withContext(Dispatchers.Default) { softenCover(it) } }
                val manager = AppWidgetManager.getInstance(app)
                for (id in ids(app)) manager.updateAppWidget(id, views(app, manager.getAppWidgetOptions(id), shown, cover, glow))
            }
        }

        /** Asks the launcher to put the widget on the Home Screen. False when it can't do that. */
        fun offer(context: Context): Boolean {
            val m = AppWidgetManager.getInstance(context)
            return m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(context, PlayerWidget::class.java), null, null)
        }

        private fun remember(app: Context) {
            val p = PlaybackBridge.player ?: return
            val meta = p.currentMediaItem?.mediaMetadata ?: return
            val live = p.mediaMetadata
            val art = meta.artworkUri?.let { ArtworkLoader.parse(it) }
            app.getSharedPreferences("widget", Context.MODE_PRIVATE).edit()
                .putString("title", (meta.title ?: live.title)?.toString().orEmpty())
                .putString("artist", (meta.artist ?: live.title ?: meta.subtitle)?.toString().orEmpty())
                .putLong("album", art?.albumId ?: -1L)
                .putLong("song", art?.songId ?: -1L)
                .apply()
        }

        private fun shown(app: Context): Shown {
            val p = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val song = p.getLong("song", -1L)
            return Shown(
                p.getString("title", "").orEmpty().ifEmpty { "Cadence" },
                p.getString("artist", "").orEmpty().ifEmpty { "Tap to choose some music" },
                if (song >= 0) ArtRequest(p.getLong("album", -1L), song) else null,
                PlaybackBridge.player?.isPlaying == true,
            )
        }

        private fun views(app: Context, options: Bundle, s: Shown, cover: Bitmap?, glow: Bitmap?): RemoteViews {
            val small = build(app, R.layout.widget_small, s, cover, glow)
            val big = build(app, R.layout.widget_big, s, cover, glow)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                return RemoteViews(mapOf(SizeF(160f, 50f) to small, SizeF(200f, 110f) to big))
            }
            return if (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= 110) big else small
        }

        private fun build(app: Context, layout: Int, s: Shown, cover: Bitmap?, glow: Bitmap?): RemoteViews = RemoteViews(app.packageName, layout).apply {
            setTextViewText(R.id.widget_title, s.title)
            setTextViewText(R.id.widget_artist, s.artist)
            if (cover != null) setImageViewBitmap(R.id.widget_cover, cover) else setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_empty)
            // Before Android 12 a widget can't round off its own picture, so the glow stays out.
            if (glow != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setImageViewBitmap(R.id.widget_glow, glow)
                setViewVisibility(R.id.widget_glow, View.VISIBLE)
                setViewVisibility(R.id.widget_shade, View.VISIBLE)
            } else {
                setViewVisibility(R.id.widget_glow, View.GONE)
                setViewVisibility(R.id.widget_shade, View.GONE)
            }
            setImageViewResource(R.id.widget_play, if (s.playing) R.drawable.widget_pause else R.drawable.widget_play)
            setContentDescription(R.id.widget_play, if (s.playing) "Pause" else "Play")
            setOnClickPendingIntent(R.id.widget_play, press(app, TOGGLE))
            setOnClickPendingIntent(R.id.widget_next, press(app, NEXT))
            if (layout == R.layout.widget_big) setOnClickPendingIntent(R.id.widget_previous, press(app, PREVIOUS))
            val open = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_OPEN_PLAYER, s.art != null)
            setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(app, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }

        private fun press(app: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(app, action.hashCode(), Intent(app, PlayerWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun rounded(b: Bitmap, side: Int, radius: Float): Bitmap {
            val square = minOf(b.width, b.height)
            val cut = Bitmap.createBitmap(b, (b.width - square) / 2, (b.height - square) / 2, square, square)
            val scaled = Bitmap.createScaledBitmap(cut, side, side, true)
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            Canvas(out).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), radius, radius, paint)
            return out
        }
    }
}
