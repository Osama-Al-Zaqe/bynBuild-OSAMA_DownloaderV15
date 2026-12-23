package com.osama.downloader

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * طلبات مباشرة إلى صفحات يوتيوب العامة، أسرع بكثير من تشغيل yt-dlp.
 * عند أي فشل يرجع التطبيق إلى المحرك الأصلي، فلا تتعطل أي وظيفة.
 */
object Fast {
    private const val AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
    private const val SEARCH = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val KEEP = 10 * 60_000L

    private val searches = ConcurrentHashMap<String, Pair<Long, List<FeedItem>>>()
    private val links = ConcurrentHashMap<String, Pair<Long, LinkInfo>>()

    private fun language() = if (Repo.get("lang", "ar") == "ar") "ar" else "en"

    private fun request(url: String, body: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", AGENT)
        c.setRequestProperty("Accept-Language", language())
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** صفحة عامة كنص (تُستخدم لصور القنوات). */
    fun page(url: String) = request(url)

    private fun tree(value: Any?): Any? = when (value) {
        is JSONObject -> {
            val map = LinkedHashMap<String, Any?>()
            value.keys().forEach { map[it] = tree(value.get(it)) }
            map
        }
        is JSONArray -> (0 until value.length()).map { tree(value.get(it)) }
        else -> value
    }

    private fun directSearch(query: String, type: String, count: Int): List<FeedItem> {
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", "2.20250925.01.00").put("hl", language())
        val context = JSONObject().put("client", client)
        val filter = when (type) {
            "channel" -> "EgIQAg=="
            "playlist" -> "EgIQAw=="
            else -> "EgIQAQ=="
        }
        var body = JSONObject().put("context", context).put("query", query).put("params", filter)
        val found = LinkedHashMap<String, FeedItem>()
        for (page in 1..4) {
            val root = try {
                tree(JSONObject(request(SEARCH, body.toString())))
            } catch (e: Exception) {
                if (found.isEmpty()) throw e else break
            }
            parseSearch(root, type).forEach { found[it.url] = it }
            val token = searchContinuation(root) ?: break
            if (found.size >= count) break
            body = JSONObject().put("context", context).put("continuation", token)
        }
        return found.values.take(count)
    }

    /** البحث السريع، ثم yt-dlp إن لم ينجح. */
    fun search(query: String, type: String, count: Int): List<FeedItem> {
        val key = "${language()}|$type|$count|$query"
        searches[key]?.let { if (System.currentTimeMillis() - it.first < KEEP) return it.second }
        val quick = try {
            directSearch(query, type, count)
        } catch (e: Exception) {
            Repo.log("fast search: ${e.message}")
            emptyList()
        }
        val result = quick.ifEmpty { Engine.search(query, type, count) }
        if (result.isNotEmpty()) searches[key] = System.currentTimeMillis() to result
        return result
    }

    private fun pageInfo(id: String): LinkInfo? {
        val html = request("https://www.youtube.com/watch?v=$id")
        val marker = html.indexOf("ytInitialPlayerResponse = {")
        if (marker < 0) return null
        val json = JSONTokener(html.substring(html.indexOf('{', marker))).nextValue() as? JSONObject ?: return null
        // فيديو خاص أو مقيد أو بث مباشر: نترك القرار للمحرك
        if (json.optJSONObject("playabilityStatus")?.optString("status") != "OK") return null
        val details = json.optJSONObject("videoDetails") ?: return null
        if (details.optString("videoId") != id || details.optBoolean("isLive")) return null
        val data = json.optJSONObject("streamingData") ?: return null
        val formats = listOf("formats", "adaptiveFormats").flatMap { data.optJSONArray(it).objects() }.map {
            val video = it.optString("mimeType").startsWith("video/")
            FormatInfo(
                if (video) it.optInt("height") else 0, video, !video || it.has("audioQuality"),
                it.optString("contentLength").toLongOrNull() ?: 0L
            )
        }
        if (formats.none { it.video && it.height > 0 }) return null
        return LinkInfo(
            Links.watchUrl(id), details.str("title"), details.str("author"), Links.thumb(id),
            details.str("shortDescription"), details.optString("lengthSeconds").toLongOrNull() ?: 0L, buildOptions(formats)
        )
    }

    private fun cacheKey(url: String) = language() + "|" + (Links.videoId(url) ?: url)

    /** الجودات الفعلية خلال ثانية تقريبًا. null يعني استخدم المحرك. */
    fun quickInfo(url: String): LinkInfo? {
        links[cacheKey(url)]?.let { if (System.currentTimeMillis() - it.first < KEEP) return it.second }
        val id = Links.videoId(url) ?: return null
        return try {
            pageInfo(id)?.also { remember(url, it) }
        } catch (e: Exception) {
            Repo.log("fast info: ${e.message}")
            null
        }
    }

    fun remember(url: String, info: LinkInfo) {
        links[cacheKey(url)] = System.currentTimeMillis() to info
    }

    /** العنوان والصورة فقط (oEmbed). */
    fun preview(url: String): FeedItem? {
        val id = Links.videoId(url) ?: return null
        return try {
            val target = URLEncoder.encode(Links.watchUrl(id), "UTF-8")
            val j = JSONObject(request("https://www.youtube.com/oembed?format=json&url=$target"))
            FeedItem(Links.watchUrl(id), j.str("title"), j.str("author_name"), Links.thumb(id))
        } catch (e: Exception) {
            Repo.log("preview: ${e.message}")
            null
        }
    }
}

data class RecentLink(val url: String, val title: String, val thumbnail: String, val seconds: Long, val at: Long)

/** عمليات البحث والتحليلات الأخيرة، محفوظة في جدول الإعدادات. */
object Recents {
    fun searches(settings: Map<String, String>): List<String> = runCatching {
        val array = JSONArray(settings["recentSearches"] ?: "[]")
        (0 until array.length()).map { array.getString(it) }
    }.getOrDefault(emptyList())

    fun links(settings: Map<String, String>): List<RecentLink> = runCatching {
        JSONArray(settings["recentLinks"] ?: "[]").objects().map {
            RecentLink(it.str("url"), it.str("title"), it.str("thumb"), it.optLong("seconds"), it.optLong("at"))
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<String>) = io { Repo.set("recentSearches", JSONArray(list).toString()) }

    fun addSearch(query: String) { save(pushRecent(searches(Repo.settings.value), query, 8) { it }) }
    fun removeSearch(query: String) { save(searches(Repo.settings.value) - query) }
    fun clearSearches() { save(emptyList()) }

    fun clearLinks() { io { Repo.set("recentLinks", "[]") } }

    fun removeLink(url: String) {
        val array = JSONArray()
        links(Repo.settings.value).filter { it.url != url }.forEach {
            array.put(JSONObject().put("url", it.url).put("title", it.title).put("thumb", it.thumbnail).put("seconds", it.seconds).put("at", it.at))
        }
        io { Repo.set("recentLinks", array.toString()) }
    }

    fun addLink(info: LinkInfo) {
        val item = RecentLink(info.url, info.title, info.thumbnail, info.seconds, System.currentTimeMillis())
        val array = JSONArray()
        pushRecent(links(Repo.settings.value), item, 12) { it.url }.forEach {
            array.put(
                JSONObject().put("url", it.url).put("title", it.title).put("thumb", it.thumbnail)
                    .put("seconds", it.seconds).put("at", it.at)
            )
        }
        io { Repo.set("recentLinks", array.toString()) }
    }
}
