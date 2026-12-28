package com.rayane.moniptv

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class BrowseActivity : AppCompatActivity() {
    private lateinit var kind: Kind
    private lateinit var search: EditText
    private lateinit var progress: View
    private lateinit var empty: TextView
    private lateinit var catAdapter: TextAdapter
    private lateinit var itemAdapter: ItemAdapter
    private var selected = "all"
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(this)
        kind = Kind.valueOf(intent.getStringExtra("kind") ?: Kind.LIVE.name)
        setContentView(R.layout.activity_browse)

        findViewById<TextView>(R.id.title).text = kind.title
        search = findViewById(R.id.search)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)

        catAdapter = TextAdapter { id ->
            selected = id
            if (query.isNotEmpty()) search.setText("")
            refresh()
        }
        catAdapter.selected = selected
        findViewById<RecyclerView>(R.id.categories).apply {
            layoutManager = LinearLayoutManager(this@BrowseActivity)
            adapter = catAdapter
        }

        itemAdapter = ItemAdapter(kind == Kind.LIVE, this::openItem, this::toggleFavorite, this::subtitleFor)
        findViewById<RecyclerView>(R.id.items).apply {
            layoutManager = if (kind == Kind.LIVE) LinearLayoutManager(this@BrowseActivity)
            else GridLayoutManager(this@BrowseActivity, 5)
            adapter = itemAdapter
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                refresh()
            }
        })

        load(false)
    }

    override fun onResume() {
        super.onResume()
        if (Repo.items.containsKey(kind)) refresh()
    }

    private fun load(force: Boolean) {
        progress.visibility = View.VISIBLE
        empty.visibility = View.GONE
        lifecycleScope.launch {
            try {
                Repo.load(kind, force)
                Repo.loadHistory()
            } catch (e: Exception) {
                progress.visibility = View.GONE
                empty.visibility = View.VISIBLE
                empty.text = e.message ?: "Erreur de chargement."
                return@launch
            }
            progress.visibility = View.GONE
            val base = listOf(Category("recent", "Récemment regardé"), Category("fav", "★ Favoris"), Category("all", "Tout"))
            catAdapter.submit(base + (Repo.categories[kind] ?: emptyList()))
            refresh()
        }
    }

    private fun refresh() {
        val all = Repo.items[kind] ?: return
        val q = query.trim().lowercase()
        val filtered = when {
            q.isNotEmpty() -> all.filter { it.name.lowercase().contains(q) }
            selected == "recent" -> recent(all)
            selected == "all" -> all
            selected == "fav" -> all.filter { Repo.favorites.contains(it.key) }
            else -> all.filter { it.categoryId == selected }
        }
        itemAdapter.submit(filtered)
        catAdapter.selected = selected
        catAdapter.notifyDataSetChanged()
        if (filtered.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.text = if (selected == "recent" && q.isEmpty())
                "Rien regardé ici pour le moment."
            else if (selected == "fav" && q.isEmpty())
                "Pas encore de favoris.\nAppui long sur OK (ou touche Menu) sur un élément pour l'ajouter."
            else "Aucun résultat."
        } else {
            empty.visibility = View.GONE
        }
    }

    /** Dans « Récemment regardé », où on en est dans cette série (ex. « Saison 2 · Épisode 3 ») */
    private fun subtitleFor(item: Item): String? {
        if (kind != Kind.SERIES || selected != "recent" || query.isNotBlank()) return null
        val e = Repo.history.firstOrNull { it.kind == "episode" && it.seriesId == item.id } ?: return null
        val s = e.season ?: return null
        val n = e.number ?: return null
        return "Saison $s · Épisode $n"
    }

    /** « Récemment regardé » de cette rubrique uniquement, du plus récent au plus ancien */
    private fun recent(all: List<Item>): List<Item> {
        val byId = all.associateBy { it.id.toString() }
        val seen = HashSet<String>()
        val out = ArrayList<Item>()
        for (e in Repo.history) {
            val id = when (kind) {
                Kind.LIVE -> if (e.kind == "live") e.itemId else null
                Kind.MOVIES -> if (e.kind == "movies") e.itemId else null
                Kind.SERIES -> if (e.kind == "episode") e.seriesId?.toString() else null
            } ?: continue
            val item = byId[id] ?: continue
            if (seen.add(id)) out.add(item)
        }
        return out
    }

    private fun openItem(item: Item, visible: List<Item>) {
        when (kind) {
            Kind.SERIES -> {
                // Récemment regardé : on relance directement l'épisode là où on s'est arrêté
                if (selected == "recent" && query.isBlank()) {
                    val e = Repo.history.firstOrNull { it.kind == "episode" && it.seriesId == item.id }
                    val p = if (e != null && e.progress < 0.95) Repo.playItem(e) else null
                    if (p != null) {
                        Repo.queue = listOf(p)
                        Repo.queueIndex = 0
                        Repo.queueIsLive = false
                        startActivity(Intent(this, PlayerActivity::class.java))
                        return
                    }
                }
                startActivity(Intent(this, SeriesActivity::class.java).putExtra("id", item.id))
            }
            Kind.MOVIES -> {
                Repo.queue = listOfNotNull(Repo.playItem(Repo.entry(item)))
                Repo.queueIndex = 0
                Repo.queueIsLive = false
                startActivity(Intent(this, PlayerActivity::class.java))
            }
            Kind.LIVE -> {
                Repo.queue = visible.mapNotNull { Repo.playItem(Repo.entry(it)) }
                Repo.queueIndex = visible.indexOf(item).coerceAtLeast(0)
                Repo.queueIsLive = true
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }
    }

    private fun toggleFavorite(item: Item, position: Int) {
        val on = Repo.toggleFavorite(item.key)
        if (position >= 0) itemAdapter.notifyItemChanged(position)
        Toast.makeText(this, if (on) "Ajouté aux favoris" else "Retiré des favoris", Toast.LENGTH_SHORT).show()
    }
}
