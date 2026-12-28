package com.rayane.moniptv

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

/** Liste de textes cliquables : catégories, saisons, épisodes */
class TextAdapter(private val onClick: (String) -> Unit) : RecyclerView.Adapter<TextAdapter.VH>() {
    private var entries: List<Category> = emptyList()
    var selected: String = ""

    fun submit(list: List<Category>) {
        entries = list
        notifyDataSetChanged()
    }

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false) as TextView)

    override fun getItemCount(): Int = entries.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = entries[position]
        holder.text.text = entry.name
        holder.text.isSelected = entry.id == selected
        holder.text.setOnClickListener { onClick(entry.id) }
    }
}

/** Chaînes (liste) ou films / séries (grille d'affiches) */
class ItemAdapter(
    private val isList: Boolean,
    private val onOpen: (Item, List<Item>) -> Unit,
    private val onFavorite: (Item, Int) -> Unit,
    private val subtitleFor: (Item) -> String? = { null }
) : RecyclerView.Adapter<ItemAdapter.VH>() {
    private var items: List<Item> = emptyList()

    fun submit(list: List<Item>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.image)
        val name: TextView = v.findViewById(R.id.name)
        val star: TextView = v.findViewById(R.id.star)
        val subtitle: TextView? = v.findViewById(R.id.subtitle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val layout = if (isList) R.layout.item_channel else R.layout.item_poster
        return VH(LayoutInflater.from(parent.context).inflate(layout, parent, false))
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.star.visibility = if (Repo.favorites.contains(item.key)) View.VISIBLE else View.INVISIBLE
        val sub = subtitleFor(item)
        holder.subtitle?.let {
            it.text = sub ?: ""
            it.visibility = if (sub != null) View.VISIBLE else View.GONE
        }
        holder.image.load(item.image) {
            crossfade(false)
            placeholder(R.drawable.placeholder)
            error(R.drawable.placeholder)
        }
        holder.itemView.setOnClickListener { onOpen(item, items) }
        holder.itemView.setOnLongClickListener {
            onFavorite(item, holder.bindingAdapterPosition)
            true
        }
        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
                onFavorite(item, holder.bindingAdapterPosition)
                true
            } else {
                false
            }
        }
        if (!isList) {
            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                val s = if (hasFocus) 1.07f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(100).start()
            }
        }
    }
}

/** Rangée « Continuer à regarder » de l'accueil */
class HistoryAdapter(private val onOpen: (HistoryEntry) -> Unit) : RecyclerView.Adapter<HistoryAdapter.VH>() {
    private var entries: List<HistoryEntry> = emptyList()

    fun submit(list: List<HistoryEntry>) {
        entries = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.image)
        val name: TextView = v.findViewById(R.id.name)
        val progress: ProgressBar = v.findViewById(R.id.progress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false))

    override fun getItemCount(): Int = entries.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = entries[position]
        holder.name.text = entry.name
        holder.image.load(entry.image) {
            crossfade(false)
            placeholder(R.drawable.placeholder)
            error(R.drawable.placeholder)
        }
        if (entry.kind != "live" && entry.progress > 0) {
            holder.progress.visibility = View.VISIBLE
            holder.progress.progress = (entry.progress * 100).toInt()
        } else {
            holder.progress.visibility = View.GONE
        }
        holder.itemView.setOnClickListener { onOpen(entry) }
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            val s = if (hasFocus) 1.06f else 1f
            v.animate().scaleX(s).scaleY(s).setDuration(100).start()
        }
    }
}
