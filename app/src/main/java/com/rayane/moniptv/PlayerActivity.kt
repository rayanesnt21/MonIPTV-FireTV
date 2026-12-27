package com.rayane.moniptv

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private var index = 0
    private var triedTs = false
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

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
        player?.release()
        player = null
    }

    private fun startPlayer() {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Repo.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val current = Repo.queue[index]
                // Certains serveurs ne donnent les chaînes qu'en .ts : on réessaie une fois
                if (Repo.queueIsLive && !triedTs && current.url.endsWith(".m3u8")) {
                    triedTs = true
                    play(current.url.removeSuffix(".m3u8") + ".ts")
                    return
                }
                showOverlay("Lecture impossible : chaîne ou fichier indisponible.", 6000)
            }
        })
        player = p
        playerView.player = p
        playCurrent()
    }

    private fun playCurrent() {
        triedTs = false
        val item = Repo.queue[index]
        showOverlay(item.title, 3500)
        play(item.url)
    }

    private fun play(url: String) {
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
    }

    private fun showOverlay(text: String, durationMs: Long) {
        overlay.text = text
        overlay.visibility = View.VISIBLE
        overlay.removeCallbacks(hideOverlay)
        overlay.postDelayed(hideOverlay, durationMs)
    }

    private fun step(delta: Int) {
        val n = Repo.queue.size
        if (n < 2) return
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
