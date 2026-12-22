package com.jellysync.player

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.jellysync.cast.CastServer
import com.jellysync.cast.CastSupport
import com.jellysync.data.Download
import com.jellysync.data.DownloadStatus
import com.jellysync.data.Store
import com.jellysync.sync.SyncEngine
import java.io.File

/**
 * Plays downloaded files on the tablet, or on a TV via Google Cast, and records how far you
 * got so Jellyfin learns what you've watched (sent straight away if online, otherwise at the
 * next sync). Later downloaded episodes of the same show play on automatically.
 *
 * While casting, the TV fetches the file from a small web server on the tablet, so it works
 * without the Jellyfin server. Closing the player stops playback on the TV.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_ID = "item_id"

        fun start(context: Context, id: String) {
            context.startActivity(Intent(context, PlayerActivity::class.java).putExtra(EXTRA_ID, id))
        }
    }

    private lateinit var playerView: PlayerView
    private lateinit var castLabel: TextView
    private var castButton: MediaRouteButton? = null

    private var exoPlayer: ExoPlayer? = null
    private var castPlayer: CastPlayer? = null
    private var current: Player? = null

    private var playlist: List<Download> = emptyList()
    private var currentIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private val saveTick = object : Runnable {
        override fun run() {
            save()
            handler.postDelayed(this, 10_000L)
        }
    }

    private val isCasting: Boolean get() = current != null && current === castPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val first = intent.getStringExtra(EXTRA_ID)?.let { Store.get(it) }
        if (first == null || !File(first.filePath).exists()) {
            Toast.makeText(this, "That file isn't available. If it's on a drive, plug the drive in.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        playlist = buildPlaylist(first)

        // ---- views ----
        playerView = PlayerView(this)
        playerView.keepScreenOn = true
        playerView.setShowSubtitleButton(true)

        castLabel = TextView(this)
        castLabel.setTextColor(Color.WHITE)
        castLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        castLabel.gravity = Gravity.CENTER
        castLabel.visibility = View.GONE

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(castLabel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val castContext = CastSupport.context(this)
        if (castContext != null) {
            try {
                val button = MediaRouteButton(this)
                CastButtonFactory.setUpMediaRouteButton(applicationContext, button)
                val params = FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP or Gravity.END)
                params.topMargin = dp(16)
                params.marginEnd = dp(16)
                root.addView(button, params)
                castButton = button
            } catch (e: Exception) {
                castButton = null
            }
        }
        setContentView(root)
        hideSystemBars()

        // The cast button shows and hides with the playback controls.
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            castButton?.visibility = visibility
        })

        // ---- players ----
        // Platform decoders first, FFmpeg for formats the tablet can't decode (DTS, TrueHD…)
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val exo = ExoPlayer.Builder(this, renderers).build()
        exo.addListener(listenerFor(exo))
        exoPlayer = exo

        if (castContext != null) {
            try {
                val cp = CastPlayer(castContext)
                cp.addListener(listenerFor(cp))
                cp.setSessionAvailabilityListener(object : SessionAvailabilityListener {
                    override fun onCastSessionAvailable() {
                        switchTo(cp)
                    }

                    override fun onCastSessionUnavailable() {
                        exoPlayer?.let { switchTo(it) }
                    }
                })
                castPlayer = cp
            } catch (e: Exception) {
                castPlayer = null
            }
        }

        val startMs = if (first.played) 0L else first.positionTicks / 10_000L
        val cp = castPlayer
        start(if (cp != null && cp.isCastSessionAvailable) cp else exo, 0, startMs)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun listenerFor(p: Player): Player.Listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (p !== current) return
            val newIndex = p.currentMediaItemIndex
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && newIndex > 0) {
                playlist.getOrNull(newIndex - 1)?.let { prev ->
                    Store.recordPlayback(prev.id, prev.runTimeTicks, true)
                }
            }
            currentIndex = newIndex
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (p !== current) return
            if (playbackState == Player.STATE_ENDED) {
                playlist.getOrNull(currentIndex)?.let { Store.recordPlayback(it.id, it.runTimeTicks, true) }
                finish()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (p !== current) return
            val message = if (p === castPlayer) {
                "The TV couldn't play this file. Its video or audio format may not be supported for casting."
            } else {
                "This file couldn't be played: ${error.errorCodeName}"
            }
            Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    /** The chosen item, then any later downloaded, unwatched episodes of the same show. */
    private fun buildPlaylist(first: Download): List<Download> {
        val seriesId = first.seriesId
        if (!first.isEpisode || seriesId == null) return listOf(first)
        val episodes = Store.downloads.value
            .filter { it.seriesId == seriesId && it.status == DownloadStatus.DONE && File(it.filePath).exists() }
            .sortedWith(compareBy<Download>({ it.season ?: 0 }, { it.episode ?: 0 }))
        val start = episodes.indexOfFirst { it.id == first.id }
        if (start < 0) return listOf(first)
        return listOf(first) + episodes.drop(start + 1).filter { !it.played }
    }

    private fun localItems(): List<MediaItem> = playlist.map {
        MediaItem.Builder()
            .setUri(Uri.fromFile(File(it.filePath)))
            .setMediaId(it.id)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(it.displayTitle).build())
            .build()
    }

    /** The same playlist, as addresses the TV can fetch from the tablet. Null if not on Wi-Fi. */
    private fun castItems(): List<MediaItem>? {
        val items = ArrayList<MediaItem>()
        for (d in playlist) {
            val file = File(d.filePath)
            val mime = CastSupport.mimeTypeFor(file)
            val url = CastServer.urlFor(this, file, mime) ?: return null
            val poster = d.posterPath?.let { File(it) }?.takeIf { it.isFile }
                ?.let { CastServer.urlFor(this, it, "image/jpeg") }
            val meta = MediaMetadata.Builder().setTitle(d.displayTitle)
            if (poster != null) meta.setArtworkUri(Uri.parse(poster))
            items.add(
                MediaItem.Builder()
                    .setUri(url)
                    .setMediaId(d.id)
                    .setMimeType(mime)
                    .setMediaMetadata(meta.build())
                    .build(),
            )
        }
        return items
    }

    private fun start(target: Player, index: Int, positionMs: Long) {
        val items = if (target === exoPlayer) localItems() else castItems()
        if (items == null) {
            Toast.makeText(this, "Couldn't cast. Connect the tablet to the same Wi-Fi as the TV.", Toast.LENGTH_LONG).show()
            try {
                CastSupport.context(this)?.sessionManager?.endCurrentSession(true)
            } catch (e: Exception) {
                // ignore
            }
            val exo = exoPlayer ?: return
            if (target !== exo) start(exo, index, positionMs)
            return
        }
        current = target
        currentIndex = index
        playerView.player = target
        target.setMediaItems(items, index, positionMs)
        target.playWhenReady = true
        target.prepare()
        updateCastUi()
    }

    /** Moves playback between the tablet and the TV, keeping your place. */
    private fun switchTo(target: Player) {
        val previous = current
        if (previous === target) return
        var index = currentIndex
        var positionMs = 0L
        if (previous != null) {
            index = previous.currentMediaItemIndex.coerceIn(0, playlist.size - 1)
            positionMs = previous.currentPosition
            save()
            previous.stop()
        }
        if (positionMs <= 0L) {
            // e.g. the TV disconnected: fall back to the last saved position
            positionMs = playlist.getOrNull(index)?.let { Store.get(it.id)?.positionTicks }?.div(10_000L) ?: 0L
        }
        start(target, index, positionMs)
    }

    private fun updateCastUi() {
        if (!::playerView.isInitialized) return
        val casting = isCasting
        castLabel.text = "Playing on ${CastSupport.deviceName(this) ?: "your TV"}"
        castLabel.visibility = if (casting) View.VISIBLE else View.GONE
        playerView.setControllerShowTimeoutMs(if (casting) 0 else 5000)
        playerView.setControllerHideOnTouch(!casting)
        if (casting) playerView.showController()
    }

    private fun save() {
        val p = current ?: return
        val d = playlist.getOrNull(p.currentMediaItemIndex) ?: return
        val position = p.currentPosition
        if (position <= 0L) return
        val duration = p.duration
        val played = duration > 0L && position >= duration * 0.9
        Store.recordPlayback(d.id, position * 10_000L, played)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(saveTick)
        handler.postDelayed(saveTick, 10_000L)
        updateCastUi()
    }

    override fun onStop() {
        super.onStop()
        save()
        // While casting, keep the TV playing (and keep saving progress) in the background.
        if (!isCasting) {
            handler.removeCallbacks(saveTick)
            exoPlayer?.pause()
        }
        SyncEngine.flushInBackground()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(saveTick)
        save()
        castPlayer?.setSessionAvailabilityListener(null)
        if (isCasting) castPlayer?.stop()
        castPlayer?.release()
        exoPlayer?.release()
        castPlayer = null
        exoPlayer = null
        current = null
        CastServer.stop()
        SyncEngine.flushInBackground()
    }
}
