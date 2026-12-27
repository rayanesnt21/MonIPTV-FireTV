package com.rayane.moniptv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private var index = 0
    private var usedFallback = false
    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }
    private val saver = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 10000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Repo.queue.isEmpty()) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.player)
        overlay = findViewById(R.id.overlay)
        index = Repo.queueIndex.coerceIn(0, Repo.queue.size - 1)
    }

    override fun onStart() {
        super.onStart()
        if (Repo.queue.isNotEmpty()) startPlayer()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(saver)
        saveProgress()
        player?.release()
        player = null
    }

    private fun isLive(item: PlayItem): Boolean = item.history?.kind == "live"

    private fun startPlayer() {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Repo.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        // Grosse mémoire tampon : priorité à la qualité et à la fluidité
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20000, 60000, 3000, 6000)
            .build()
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setLoadControl(loadControl)
            .build()
        // Toujours la meilleure qualité disponible, jamais de baisse automatique
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setForceHighestSupportedBitrate(true)
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val current = Repo.queue[index]
                // Le flux d'origine (.ts) ne passe pas : on essaie la version .m3u8
                if (!usedFallback && current.fallback != null) {
                    usedFallback = true
                    play(current.fallback, 0)
                    return
                }
                showOverlay("Lecture impossible : chaîne ou fichier indisponible.", 6000)
            }
        })
        player = p
        playerView.player = p
        playCurrent()
        handler.removeCallbacks(saver)
        handler.postDelayed(saver, 10000)
    }

    private fun playCurrent() {
        usedFallback = false
        val item = Repo.queue[index]
        val start = if (isLive(item)) 0L else ((item.history?.position ?: 0.0) * 1000).toLong()
        showOverlay(if (start > 5000) "${item.title}\nReprise à ${format(start / 1000)}" else item.title, 3500)
        play(item.url, start)
        if (isLive(item)) item.history?.let { Repo.saveHistory(it) }
    }

    private fun play(url: String, startMs: Long) {
        val p = player ?: return
        if (startMs > 5000) p.setMediaItem(MediaItem.fromUri(url), startMs) else p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
    }

    private fun saveProgress() {
        val p = player ?: return
        val item = Repo.queue.getOrNull(index) ?: return
        if (isLive(item)) return
        val entry = item.history ?: return
        val d = p.duration
        if (d == C.TIME_UNSET || d <= 0) return
        entry.position = p.currentPosition / 1000.0
        entry.duration = d / 1000.0
        Repo.saveHistory(entry)
    }

    private fun showOverlay(text: String, durationMs: Long) {
        overlay.text = text
        overlay.visibility = View.VISIBLE
        overlay.removeCallbacks(hideOverlay)
        overlay.postDelayed(hideOverlay, durationMs)
    }

    private fun format(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun step(delta: Int) {
        val n = Repo.queue.size
        if (n < 2) return
        saveProgress()
        index = (index + delta + n) % n
        Repo.queueIndex = index
        playCurrent()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && Repo.queue.size > 1 && !playerView.isControllerFullyVisible) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    step(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    step(1)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
