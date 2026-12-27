package com.rayane.moniptv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch

class SeriesActivity : AppCompatActivity() {
    private var episodes: List<Episode> = emptyList()
    private var season = 1
    private lateinit var series: Item
    private lateinit var seasonAdapter: TextAdapter
    private lateinit var episodeAdapter: TextAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(this)
        val id = intent.getIntExtra("id", -1)
        val found = Repo.items[Kind.SERIES]?.firstOrNull { it.id == id }
        if (found == null) {
            finish()
            return
        }
        series = found
        setContentView(R.layout.activity_series)

        findViewById<TextView>(R.id.title).text = series.name
        findViewById<ImageView>(R.id.poster).load(series.image) {
            placeholder(R.drawable.placeholder)
            error(R.drawable.placeholder)
        }
        val fav = findViewById<Button>(R.id.fav)
        fun updateFav() {
            fav.text = if (Repo.favorites.contains(series.key)) "★ Dans mes favoris" else "☆ Ajouter aux favoris"
        }
        updateFav()
        fav.setOnClickListener {
            Repo.toggleFavorite(series.key)
            updateFav()
        }

        seasonAdapter = TextAdapter { key ->
            season = key.toIntOrNull() ?: 1
            showSeason()
        }
        findViewById<RecyclerView>(R.id.seasons).apply {
            layoutManager = LinearLayoutManager(this@SeriesActivity)
            adapter = seasonAdapter
        }

        episodeAdapter = TextAdapter { key -> play(key) }
        findViewById<RecyclerView>(R.id.episodes).apply {
            layoutManager = LinearLayoutManager(this@SeriesActivity)
            adapter = episodeAdapter
        }

        val progress = findViewById<View>(R.id.progress)
        val empty = findViewById<TextView>(R.id.empty)
        lifecycleScope.launch {
            try {
                episodes = Repo.episodes(series)
            } catch (e: Exception) {
                progress.visibility = View.GONE
                empty.visibility = View.VISIBLE
                empty.text = e.message ?: "Erreur de chargement."
                return@launch
            }
            progress.visibility = View.GONE
            if (episodes.isEmpty()) {
                empty.visibility = View.VISIBLE
                empty.text = "Aucun épisode disponible."
                return@launch
            }
            val seasons = episodes.map { it.season }.distinct().sorted()
            // On ouvre directement la saison où on en était
            val last = Repo.history.firstOrNull { it.kind == "episode" && it.seriesId == series.id }?.season
            season = if (last != null && last in seasons) last else seasons.first()
            seasonAdapter.submit(seasons.map { Category(it.toString(), "Saison $it") })
            showSeason()
        }
    }

    private fun current(): List<Episode> = episodes.filter { it.season == season }

    private fun showSeason() {
        seasonAdapter.selected = season.toString()
        seasonAdapter.notifyDataSetChanged()
        episodeAdapter.submit(current().map { Category(it.id, "Épisode ${it.number}  ·  ${it.title}") })
    }

    private fun play(episodeId: String) {
        val list = current()
        Repo.queue = list.mapNotNull { Repo.playItem(Repo.entry(it, series)) }
        Repo.queueIndex = list.indexOfFirst { it.id == episodeId }.coerceAtLeast(0)
        Repo.queueIsLive = false
        startActivity(Intent(this, PlayerActivity::class.java))
    }
}
