package com.rayane.moniptv

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Kind(val title: String, val catAction: String, val listAction: String) {
    LIVE("TV en direct", "get_live_categories", "get_live_streams"),
    MOVIES("Films", "get_vod_categories", "get_vod_streams"),
    SERIES("Séries", "get_series_categories", "get_series")
}

data class Category(val id: String, val name: String)

data class Item(
    val id: Int,
    val kind: Kind,
    val name: String,
    val image: String?,
    val categoryId: String,
    val ext: String
) {
    val key: String get() = "${kind.name}-$id"
}

data class Episode(val id: String, val season: Int, val number: Int, val title: String, val ext: String)

data class PlayItem(
    val title: String,
    val url: String,
    val fallback: String? = null,
    val history: HistoryEntry? = null
)

/** Une ligne de l'historique, partagée avec l'appli iPhone (mêmes noms de champs) */
data class HistoryEntry(
    val id: String,
    val kind: String,
    val itemId: String,
    val name: String,
    val image: String?,
    val ext: String?,
    val seriesId: Int?,
    val season: Int?,
    val number: Int?,
    var position: Double,
    var duration: Double,
    var updated: Double
) {
    val progress: Double get() = if (duration > 0) (position / duration).coerceIn(0.0, 1.0) else 0.0

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("kind", kind)
        o.put("itemId", itemId)
        o.put("name", name)
        image?.let { o.put("image", it) }
        ext?.let { o.put("ext", it) }
        seriesId?.let { o.put("seriesId", it) }
        season?.let { o.put("season", it) }
        number?.let { o.put("number", it) }
        o.put("position", position)
        o.put("duration", duration)
        o.put("updated", updated)
        return o
    }

    companion object {
        fun from(o: JSONObject): HistoryEntry? {
            val id = o.optString("id")
            if (id.isEmpty()) return null
            fun int(k: String): Int? = if (o.has(k) && !o.isNull(k)) o.optInt(k) else null
            fun str(k: String): String? = if (o.has(k) && !o.isNull(k)) o.optString(k).takeIf { it.isNotEmpty() } else null
            return HistoryEntry(
                id = id,
                kind = o.optString("kind"),
                itemId = o.optString("itemId"),
                name = o.optString("name"),
                image = str("image"),
                ext = str("ext"),
                seriesId = int("seriesId"),
                season = int("season"),
                number = int("number"),
                position = o.optDouble("position", 0.0),
                duration = o.optDouble("duration", 0.0),
                updated = o.optDouble("updated", 0.0)
            )
        }
    }
}

data class Account(val name: String, val server: String, val user: String, val pass: String) {
    val base: String
        get() {
            var s = server.trim().trimEnd('/')
            if (!s.startsWith("http", ignoreCase = true)) s = "http://$s"
            return s
        }
}

/** Données partagées par tous les écrans */
object Repo {
    const val UA = "IPTVSmartersPlayer"
    private const val HISTORY_BASE = "https://moniptv-historique-default-rtdb.europe-west1.firebasedatabase.app/h/"

    var account: Account? = null
    var expiry: String? = null
    val categories = HashMap<Kind, List<Category>>()
    val items = HashMap<Kind, List<Item>>()
    val favorites = HashSet<String>()
    val history = ArrayList<HistoryEntry>()

    // File de lecture (évite de passer de grosses listes entre écrans)
    var queue: List<PlayItem> = emptyList()
    var queueIndex = 0
    var queueIsLive = false

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("moniptv", Context.MODE_PRIVATE)
        prefs = p
        val server = p.getString("server", null)
        if (server != null) {
            account = Account(
                p.getString("name", "") ?: "",
                server,
                p.getString("user", "") ?: "",
                p.getString("pass", "") ?: ""
            )
        }
        favorites.addAll(p.getStringSet("favs", emptySet()) ?: emptySet())
    }

    fun save(a: Account) {
        account = a
        prefs?.edit()
            ?.putString("name", a.name)
            ?.putString("server", a.server)
            ?.putString("user", a.user)
            ?.putString("pass", a.pass)
            ?.apply()
    }

    fun logout() {
        account = null
        expiry = null
        history.clear()
        items.clear()
        categories.clear()
        prefs?.edit()?.remove("name")?.remove("server")?.remove("user")?.remove("pass")?.apply()
    }

    /** Ajoute ou retire un favori. Renvoie true s'il est maintenant en favori. */
    fun toggleFavorite(key: String): Boolean {
        val nowOn = if (favorites.contains(key)) {
            favorites.remove(key)
            false
        } else {
            favorites.add(key)
            true
        }
        prefs?.edit()?.putStringSet("favs", HashSet(favorites))?.apply()
        return nowOn
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private suspend fun get(a: Account, action: String?): String = withContext(Dispatchers.IO) {
        var u = "${a.base}/player_api.php?username=${enc(a.user)}&password=${enc(a.pass)}"
        if (action != null) u += "&action=$action"
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        try {
            val code = try {
                c.responseCode
            } catch (e: IOException) {
                throw IOException("Impossible de joindre le serveur. Vérifie l'adresse (avec le port, ex. :8080) et ta connexion.")
            }
            if (code != 200) throw IOException("Le serveur répond « erreur $code ». Vérifie l'adresse et le mot de passe.")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    suspend fun check(a: Account) {
        val text = get(a, null)
        val o = try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw IOException("Réponse illisible : vérifie l'adresse du serveur.")
        }
        val u = o.optJSONObject("user_info")
            ?: throw IOException("Ce serveur ne répond pas comme un serveur IPTV (Xtream).")
        if (u.optString("auth") != "1") throw IOException("Identifiant ou mot de passe refusé.")
        val status = u.optString("status")
        if (status.isNotEmpty() && status != "Active") throw IOException("Abonnement : $status")
        val exp = u.optString("exp_date").toLongOrNull()
        expiry = exp?.let { SimpleDateFormat("d MMMM yyyy", Locale.FRANCE).format(Date(it * 1000)) }
    }

    private fun clean(s: String?): String? = s?.takeIf { it.isNotBlank() && it != "null" }

    private fun objects(text: String): List<JSONObject> {
        val arr = try {
            JSONArray(text)
        } catch (e: JSONException) {
            return emptyList()
        }
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    suspend fun load(kind: Kind, force: Boolean = false) {
        val a = account ?: return
        if (!force && items.containsKey(kind)) return
        val catsText = try {
            get(a, kind.catAction)
        } catch (e: IOException) {
            "[]"
        }
        val listText = get(a, kind.listAction)
        val parsed = withContext(Dispatchers.Default) {
            val cats = objects(catsText).mapNotNull { o ->
                val id = clean(o.optString("category_id")) ?: return@mapNotNull null
                Category(id, clean(o.optString("category_name")) ?: "Autres")
            }
            val idKey = if (kind == Kind.SERIES) "series_id" else "stream_id"
            val imageKey = if (kind == Kind.SERIES) "cover" else "stream_icon"
            val list = objects(listText).mapNotNull { o ->
                val id = o.optString(idKey).toIntOrNull() ?: return@mapNotNull null
                Item(
                    id = id,
                    kind = kind,
                    name = clean(o.optString("name")) ?: "Sans nom",
                    image = clean(o.optString(imageKey)),
                    categoryId = o.optString("category_id"),
                    ext = clean(o.optString("container_extension")) ?: "mp4"
                )
            }
            Pair(cats, list)
        }
        categories[kind] = parsed.first
        items[kind] = parsed.second
    }

    suspend fun episodes(series: Item): List<Episode> {
        val a = account ?: return emptyList()
        val text = get(a, "get_series_info&series_id=${series.id}")
        return withContext(Dispatchers.Default) {
            val o = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw IOException("Série introuvable.")
            }
            val out = ArrayList<Episode>()
            fun add(arr: JSONArray, season: Int) {
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    val id = clean(e.optString("id")) ?: continue
                    val s = e.optString("season").toIntOrNull() ?: season
                    val n = e.optString("episode_num").toIntOrNull() ?: 0
                    out.add(
                        Episode(
                            id = id,
                            season = s,
                            number = n,
                            title = clean(e.optString("title")) ?: "Épisode $n",
                            ext = clean(e.optString("container_extension")) ?: "mp4"
                        )
                    )
                }
            }
            val eps = o.opt("episodes")
            if (eps is JSONObject) {
                val keys = eps.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    eps.optJSONArray(k)?.let { add(it, k.toIntOrNull() ?: 0) }
                }
            } else if (eps is JSONArray) {
                for (i in 0 until eps.length()) eps.optJSONArray(i)?.let { add(it, i + 1) }
            }
            out.sortedWith(compareBy<Episode>({ it.season }, { it.number }))
        }
    }

    fun url(item: Item): String {
        val a = account ?: return ""
        val u = enc(a.user)
        val p = enc(a.pass)
        return when (item.kind) {
            Kind.LIVE -> "${a.base}/live/$u/$p/${item.id}.ts"
            Kind.MOVIES -> "${a.base}/movie/$u/$p/${item.id}.${item.ext}"
            Kind.SERIES -> ""
        }
    }

    fun url(e: Episode): String {
        val a = account ?: return ""
        return "${a.base}/series/${enc(a.user)}/${enc(a.pass)}/${e.id}.${e.ext}"
    }

    // ---------- Historique partagé (Firebase)

    /** Clé secrète de l'historique, calculée à partir du compte : identique sur l'iPhone et la Fire TV */
    private val syncKey: String?
        get() {
            val a = account ?: return null
            val raw = "moniptv|${a.base.lowercase()}|${a.user}|${a.pass}"
            return MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

    suspend fun loadHistory() {
        val k = syncKey ?: return
        val text = withContext(Dispatchers.IO) {
            try {
                val c = URL(HISTORY_BASE + k + ".json").openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 15000
                try {
                    if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                null
            }
        } ?: return
        val list = ArrayList<HistoryEntry>()
        try {
            val o = JSONObject(text)
            val keys = o.keys()
            while (keys.hasNext()) {
                o.optJSONObject(keys.next())?.let { HistoryEntry.from(it) }?.let { list.add(it) }
            }
        } catch (e: JSONException) {
            // historique vide
        }
        list.sortByDescending { it.updated }
        history.clear()
        history.addAll(list)
    }

    fun saveHistory(entry: HistoryEntry) {
        val e = entry.copy(updated = System.currentTimeMillis().toDouble())
        history.removeAll { it.id == e.id }
        history.add(0, e)
        val k = syncKey ?: return
        val body = e.toJson().toString()
        Thread {
            try {
                val c = URL(HISTORY_BASE + k + "/" + e.id + ".json").openConnection() as HttpURLConnection
                c.requestMethod = "PUT"
                c.doOutput = true
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                c.responseCode
                c.disconnect()
            } catch (ex: Exception) {
                // pas de réseau : tant pis pour cette sauvegarde
            }
        }.start()
    }

    private fun resumed(e: HistoryEntry): HistoryEntry {
        val saved = history.firstOrNull { it.id == e.id }
        if (saved != null && saved.progress < 0.95) {
            e.position = saved.position
            e.duration = saved.duration
        }
        return e
    }

    fun entry(item: Item): HistoryEntry {
        val kind = if (item.kind == Kind.LIVE) "live" else "movies"
        return resumed(
            HistoryEntry("$kind-${item.id}", kind, item.id.toString(), item.name, item.image, item.ext,
                null, null, null, 0.0, 0.0, 0.0)
        )
    }

    fun entry(ep: Episode, series: Item): HistoryEntry = resumed(
        HistoryEntry("ep-${ep.id}", "episode", ep.id, "${series.name} · S${ep.season} E${ep.number}",
            series.image, ep.ext, series.id, ep.season, ep.number, 0.0, 0.0, 0.0)
    )

    fun playItem(e: HistoryEntry): PlayItem? {
        val a = account ?: return null
        val u = enc(a.user)
        val p = enc(a.pass)
        val url = when (e.kind) {
            "live" -> "${a.base}/live/$u/$p/${e.itemId}.ts"
            "movies" -> "${a.base}/movie/$u/$p/${e.itemId}.${e.ext ?: "mp4"}"
            "episode" -> "${a.base}/series/$u/$p/${e.itemId}.${e.ext ?: "mp4"}"
            else -> return null
        }
        val fallback = if (e.kind == "live") "${a.base}/live/$u/$p/${e.itemId}.m3u8" else null
        return PlayItem(e.name, url, fallback, e)
    }
}
