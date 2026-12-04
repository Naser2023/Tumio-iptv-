package app.tumio

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Episode(val id: String, val season: Int, val number: Int, val title: String, val thumb: String?)

data class Meta(
    val id: String, val type: String, val name: String, val poster: String?, val background: String?,
    val description: String, val year: String, val rating: String, val genres: List<String>,
    val episodes: List<Episode> = emptyList(), val trailerId: String? = null
)

data class Addon(val base: String, val name: String, val resources: List<String>)

data class Stream(
    val title: String, val url: String, val external: Boolean = false,
    val infoHash: String? = null, val fileIdx: Int? = null, val sources: List<String> = emptyList()
)

data class StreamResult(val playable: List<Stream>, val torrents: Int, val addonsAsked: Int, val failed: Int)

object Parse {
    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() } else null

    fun meta(o: JSONObject): Meta {
        val genres = mutableListOf<String>()
        o.optJSONArray("genres")?.let { for (i in 0 until it.length()) genres += it.optString(i) }
        val eps = mutableListOf<Episode>()
        o.optJSONArray("videos")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val season = v.optInt("season", 0)
                val num = v.optInt("episode", v.optInt("number", 0))
                eps += Episode(v.optString("id"), season, num, v.str("title") ?: v.str("name") ?: "Episode $num", v.str("thumbnail"))
            }
        }
        var trailer: String? = null
        o.optJSONArray("trailerStreams")?.optJSONObject(0)?.let { trailer = it.str("ytId") }
        return Meta(
            o.optString("id"), o.optString("type"), o.optString("name"), o.str("poster"), o.str("background"),
            o.str("description") ?: "", o.str("releaseInfo") ?: o.str("year") ?: "", o.str("imdbRating") ?: "",
            genres, eps, trailer
        )
    }

    fun catalog(json: String): List<Meta> {
        val arr = JSONObject(json).optJSONArray("metas") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::meta) }
    }

    fun metaResponse(json: String): Meta? = JSONObject(json).optJSONObject("meta")?.let(::meta)

    fun manifest(base: String, json: String): Addon {
        val o = JSONObject(json)
        val res = mutableListOf<String>()
        o.optJSONArray("resources")?.let { a ->
            for (i in 0 until a.length()) {
                val r = a.get(i)
                res += if (r is JSONObject) r.optString("name") else r.toString()
            }
        }
        return Addon(base, o.optString("name", "Addon"), res)
    }

    fun streams(json: String): List<Stream> {
        val arr = JSONObject(json).optJSONArray("streams") ?: return emptyList()
        val out = mutableListOf<Stream>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val url = s.str("url") ?: continue
            if (!url.startsWith("http")) continue
            val t = listOfNotNull(s.str("name"), s.str("title") ?: s.str("description")).joinToString(" - ").replace("\n", " ")
            out += Stream(t.ifBlank { "Stream" }, url)
        }
        return out
    }

    /** Torrent streams (infoHash without a direct url), as returned by Stremio torrent addons. */
    fun torrents(json: String): List<Stream> {
        val arr = JSONObject(json).optJSONArray("streams") ?: return emptyList()
        val out = mutableListOf<Stream>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            if (s.str("url") != null) continue
            val hash = s.str("infoHash")?.trim()?.lowercase() ?: continue
            if (!Regex("[0-9a-f]{40}").matches(hash)) continue
            val src = mutableListOf<String>()
            s.optJSONArray("sources")?.let { a -> for (k in 0 until a.length()) src += a.optString(k) }
            val t = listOfNotNull(s.str("name"), s.str("title") ?: s.str("description")).joinToString(" - ").replace("\n", " ")
            out += Stream(t.ifBlank { "Torrent" }, "", false, hash, if (s.has("fileIdx") && !s.isNull("fileIdx")) s.optInt("fileIdx") else null, src)
        }
        return out
    }

    private val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce", "udp://open.tracker.cl:1337/announce",
        "udp://tracker.torrent.eu.org:451/announce", "udp://exodus.desync.com:6969/announce",
        "udp://open.stealth.si:80/announce"
    )

    /** Builds a magnet link from a Stremio stream's infoHash and "sources" (entries like "tracker:udp://..."). */
    fun magnet(hash: String, name: String, sources: List<String>): String {
        val trackers = (sources.mapNotNull {
            when {
                it.startsWith("tracker:") -> it.removePrefix("tracker:")
                it.startsWith("udp://") || it.startsWith("http://") || it.startsWith("https://") -> it
                else -> null
            }
        } + DEFAULT_TRACKERS).distinct()
        val sb = StringBuilder("magnet:?xt=urn:btih:").append(hash)
        sb.append("&dn=").append(URLEncoder.encode(name.take(80), "UTF-8"))
        trackers.forEach { sb.append("&tr=").append(URLEncoder.encode(it, "UTF-8")) }
        return sb.toString()
    }

    fun torrentCount(json: String): Int {
        val arr = JSONObject(json).optJSONArray("streams") ?: return 0
        var n = 0
        for (i in 0 until arr.length()) { val o = arr.optJSONObject(i) ?: continue; if (o.str("infoHash") != null && o.str("url") == null) n++ }
        return n
    }

    fun externalLinks(json: String): List<Stream> {
        val arr = JSONObject(json).optJSONArray("streams") ?: return emptyList()
        val out = mutableListOf<Stream>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val ext = s.str("externalUrl") ?: s.str("ytId")?.let { "https://www.youtube.com/watch?v=$it" } ?: continue
            if (!ext.startsWith("http")) continue
            out += Stream((s.str("name") ?: s.str("title") ?: "Open link") + " (opens in browser)", ext, true)
        }
        return out
    }

    private fun anyStr(o: JSONObject, k: String): String {
        val v = o.opt(k) ?: return ""
        return if (v is JSONArray) v.optString(0) else v.toString()
    }

    fun archiveCatalog(json: String): List<Meta> {
        val arr = JSONObject(json).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val out = mutableListOf<Meta>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            if (anyStr(d, "mediatype") != "movies") continue
            val id = d.optString("identifier"); if (id.isBlank()) continue
            val desc = anyStr(d, "description").replace(Regex("<[^>]*>"), " ").trim()
            out += Meta("ia:$id", "movie", anyStr(d, "title").ifBlank { id }, "https://archive.org/services/img/$id", null, desc,
                anyStr(d, "year"), "", listOf("Public Domain"))
        }
        return out
    }

    fun archiveFiles(id: String, json: String): List<Stream> {
        val files = JSONObject(json).optJSONArray("files") ?: return emptyList()
        val out = mutableListOf<Pair<Long, Stream>>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val name = f.optString("name")
            if (!name.endsWith(".mp4", true)) continue
            val size = f.optString("size").toLongOrNull() ?: 0L
            val enc = name.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            out += size to Stream("Internet Archive: $name (${size / 1048576} MB)", "https://archive.org/download/$id/$enc")
        }
        return out.sortedBy { it.first }.map { it.second }
    }

    /** Accepts stremio://host/path/manifest.json or https://... and returns the base URL (no manifest.json). */
    fun addonBase(input: String): String {
        var u = input.trim()
        if (u.startsWith("stremio://")) u = "https://" + u.removePrefix("stremio://")
        u = u.removeSuffix("/manifest.json").trimEnd('/')
        return u
    }
}

object Api {
    const val CINEMETA = "https://v3-cinemeta.strem.io"
    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    fun get(url: String): String {
        http.newCall(Request.Builder().url(url).header("User-Agent", "Tumio/1.0").build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun catalog(type: String, genre: String? = null): List<Meta> {
        val extra = if (genre != null) "/genre=${enc(genre)}" else ""
        return Parse.catalog(get("$CINEMETA/catalog/$type/top$extra.json"))
    }

    fun search(q: String): List<Meta> =
        listOf("movie", "series").flatMap { runCatching { Parse.catalog(get("$CINEMETA/catalog/$it/top/search=${enc(q)}.json")) }.getOrDefault(emptyList()) }

    fun meta(type: String, id: String): Meta? = if (id.startsWith("ia:")) null else Parse.metaResponse(get("$CINEMETA/meta/$type/${enc(id)}.json"))

    fun addUrl(input: String): Addon {
        val base = Parse.addonBase(input)
        return Parse.manifest(base, get("$base/manifest.json"))
    }

    fun streams(addons: List<Addon>, type: String, id: String): StreamResult {
        if (id.startsWith("ia:")) {
            val ident = id.removePrefix("ia:")
            val list = runCatching { Parse.archiveFiles(ident, get("https://archive.org/metadata/$ident")) }.getOrDefault(emptyList())
            return StreamResult(list, 0, 1, if (list.isEmpty()) 1 else 0)
        }
        val asked = addons.filter { it.resources.contains("stream") }
        val play = mutableListOf<Stream>(); var torrents = 0; var failed = 0
        for (a in asked) {
            runCatching {
                val j = get("${a.base}/stream/$type/${enc(id)}.json")
                play += Parse.streams(j).map { it.copy(title = "${a.name}: ${it.title}") }
                play += Parse.torrents(j).map { it.copy(title = "${a.name}: ${it.title}") }
                play += Parse.externalLinks(j).map { it.copy(title = "${a.name}: ${it.title}") }
                torrents += Parse.torrentCount(j)
            }.onFailure { failed++ }
        }
        return StreamResult(play, torrents, asked.size, failed)
    }

    fun freeCatalog(): List<Meta> {
        val q = enc("collection:feature_films AND mediatype:movies")
        val url = "https://archive.org/advancedsearch.php?q=$q&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=year&fl%5B%5D=description&fl%5B%5D=mediatype&sort%5B%5D=downloads%20desc&rows=30&page=1&output=json"
        return Parse.archiveCatalog(get(url))
    }
}

class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("tumio", Context.MODE_PRIVATE)

    fun addons(): List<Addon> {
        val arr = JSONArray(sp.getString("addons", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val r = o.getJSONArray("res")
            Addon(o.getString("base"), o.getString("name"), (0 until r.length()).map { i -> r.getString(i) })
        }
    }

    fun saveAddons(list: List<Addon>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("base", it.base).put("name", it.name).put("res", JSONArray(it.resources))) }
        sp.edit().putString("addons", arr.toString()).apply()
    }

    fun myList(): List<Meta> {
        val arr = JSONArray(sp.getString("list", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Meta(o.getString("id"), o.getString("type"), o.getString("name"), o.optString("poster").ifBlank { null },
                o.optString("bg").ifBlank { null }, "", "", "", emptyList())
        }
    }

    fun toggle(m: Meta) {
        val cur = myList().toMutableList()
        if (cur.any { it.id == m.id }) cur.removeAll { it.id == m.id } else cur.add(0, m)
        val arr = JSONArray()
        cur.forEach { arr.put(JSONObject().put("id", it.id).put("type", it.type).put("name", it.name).put("poster", it.poster ?: "").put("bg", it.background ?: "")) }
        sp.edit().putString("list", arr.toString()).apply()
    }

    fun inList(id: String) = myList().any { it.id == id }
}
