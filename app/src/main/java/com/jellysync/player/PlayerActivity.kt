package com.jellysync.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.jellysync.data.Download
import com.jellysync.data.DownloadStatus
import com.jellysync.data.Store
import com.jellysync.sync.SyncEngine
import java.io.File

/**
 * Plays downloaded files and records how far you got, so Jellyfin learns what you've
 * watched (sent straight away if online, otherwise at the next sync).
 * Following downloaded episodes of the same show play on automatically.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_ID = "item_id"

        fun start(context: Context, id: String) {
            context.startActivity(Intent(context, PlayerActivity::class.java).putExtra(EXTRA_ID, id))
        }
    }

    private var player: ExoPlayer? = null
    private var playlist: List<Download> = emptyList()
    private var currentIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private val saveTick = object : Runnable {
        override fun run() {
            save()
            handler.postDelayed(this, 10_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val first = intent.getStringExtra(EXTRA_ID)?.let { Store.get(it) }
        if (first == null || !File(first.filePath).exists()) {
            Toast.makeText(this, "That file isn't available. If it's on a drive, plug the drive in.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        playlist = buildPlaylist(first)

        val view = PlayerView(this)
        view.keepScreenOn = true
        view.setShowSubtitleButton(true)
        setContentView(view)
        hideSystemBars()

        // Platform decoders first, FFmpeg for formats the tablet can't decode (DTS, TrueHD…)
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val p = ExoPlayer.Builder(this, renderers).build()
        player = p
        view.player = p

        val items = playlist.map {
            MediaItem.Builder().setUri(Uri.fromFile(File(it.filePath))).setMediaId(it.id).build()
        }
        val startMs = if (first.played) 0L else first.positionTicks / 10_000L
        p.setMediaItems(items, 0, startMs)
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val newIndex = p.currentMediaItemIndex
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && newIndex > 0) {
                    playlist.getOrNull(newIndex - 1)?.let { prev ->
                        Store.recordPlayback(prev.id, prev.runTimeTicks, true)
                    }
                }
                currentIndex = newIndex
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    playlist.getOrNull(currentIndex)?.let { Store.recordPlayback(it.id, it.runTimeTicks, true) }
                    finish()
                }
            }
        })
        p.prepare()
        p.playWhenReady = true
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

    private fun save() {
        val p = player ?: return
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
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(saveTick)
        save()
        player?.pause()
        SyncEngine.flushInBackground()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(saveTick)
        player?.release()
        player = null
    }
}
