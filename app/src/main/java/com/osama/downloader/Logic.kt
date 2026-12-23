package com.osama.downloader

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** منطق خالص بلا اعتماد على أندرويد حتى يمكن اختباره. */
object Links {
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val idRegex = Regex("[A-Za-z0-9_-]{11}")

    fun normalize(raw: String): String? {
        val url = urlRegex.find(raw.trim())?.value ?: return null
        val host = runCatching { URL(url).host }.getOrNull()
        return if (host.isNullOrBlank()) null else url
    }

    private fun host(url: String) =
        runCatching { URL(url).host.lowercase(Locale.US).trimEnd('.') }.getOrDefault("")

    fun isYouTube(url: String): Boolean {
        val h = host(url)
        return listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com")
            .any { h == it || h.endsWith(".$it") }
    }

    private fun query(url: String, name: String): String? =
        url.substringAfter('?', "").substringBefore('#').split('&')
            .firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.takeIf { it.isNotBlank() }

    fun videoId(url: String): String? {
        if (!isYouTube(url)) return null
        val parts = runCatching { URL(url).path }.getOrDefault("").trim('/').split('/')
        val id = when {
            host(url).endsWith("youtu.be") -> parts.firstOrNull()
            parts.firstOrNull() in listOf("shorts", "embed", "live") -> parts.getOrNull(1)
            parts.firstOrNull() == "watch" -> query(url, "v")
            else -> null
        }
        return id?.takeIf { idRegex.matches(it) }
    }

    /** رابط فيديو قصير (Shorts) من يوتيوب. */
    fun isShortLink(url: String): Boolean {
        if (!isYouTube(url)) return false
        return runCatching { URL(url).path }.getOrDefault("").trim('/').substringBefore('/') == "shorts"
    }

    fun playlistId(url: String): String? =
        if (isYouTube(url)) query(url, "list")?.takeIf { Regex("[A-Za-z0-9_-]+").matches(it) } else null

    fun isChannel(url: String): Boolean {
        if (!isYouTube(url)) return false
        val path = runCatching { URL(url).path }.getOrDefault("")
        return listOf("/@", "/channel/", "/c/", "/user/").any { path.startsWith(it) }
    }

    fun isPlaylist(url: String) = playlistId(url) != null && videoId(url) == null

    /** رابط تبويب الفيديوهات في القناة. */
    fun channelVideos(url: String): String {
        val base = url.substringBefore('?').trimEnd('/')
        val tab = listOf("/featured", "/videos", "/shorts", "/streams", "/playlists", "/about")
            .firstOrNull { base.endsWith(it) }
        return (if (tab == null) base else base.removeSuffix(tab)) + "/videos"
    }

    fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"
    fun thumb(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    /** روابط الغلاف بأعلى جودة أولًا؛ hqdefault بشريط أسود يُقص تلقائيًا في العرض. */
    fun thumbsBest(id: String) = listOf("maxresdefault", "hqdefault", "mqdefault").map { "https://i.ytimg.com/vi/$id/$it.jpg" }

    fun fileName(url: String): String {
        val last = runCatching { URI(url).rawPath }.getOrNull()?.substringAfterLast('/')
            ?: url.substringBefore('?').substringAfterLast('/')
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
    }
}

val COVER_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
val MEDIA_EXTENSIONS = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp", "ts", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

fun resolveUrl(base: String, ref: String) = URL(URL(base), ref.trim()).toString()

data class Progress(val percent: Float, val total: Long, val speed: Long)

private val progressRegex =
    Regex("""\[download]\s+([\d.]+)%(?:\s+of\s+~?\s*([\d.]+)\s*([KMGT]?i?B))?(?:\s+at\s+([\d.]+)\s*([KMGT]?i?B)/s)?""")

private fun toBytes(number: String, unit: String): Long {
    val value = number.toDoubleOrNull() ?: return 0L
    val power = "KMGT".indexOf(unit.firstOrNull() ?: 'B') + 1
    return (value * Math.pow(1024.0, power.toDouble())).toLong()
}

/** يقرأ سطر تقدم yt-dlp. */
fun parseProgress(line: String): Progress? {
    val m = progressRegex.find(line) ?: return null
    val (percent, total, totalUnit, speed, speedUnit) = m.destructured
    return Progress(percent.toFloatOrNull() ?: return null, toBytes(total, totalUnit), toBytes(speed, speedUnit))
}

/** صيغة yt-dlp: فيديو بالدقة المطلوبة مع أفضل صوت (يدمجهما FFmpeg). */
fun formatSelector(height: Int): String =
    if (height <= 0) "bv*+ba/b"
    else "bv*[height=$height]+ba/b[height=$height]/bv*[height<=$height]+ba/b[height<=$height]/bv*+ba/b"

fun folderParts(template: String, channel: String): List<String> =
    template.split('/').filter { it.isNotBlank() }
        .map { if (it == "{channel}") safeName(channel.ifBlank { "Unknown" }) else safeName(it) }

data class FeedItem(
    val url: String, val title: String, val channel: String = "", val thumbnail: String = "",
    val published: String = "", val seconds: Long = 0
)
data class Feed(val title: String, val image: String, val items: List<FeedItem>)

/** قوائم M3U ذات روابط مباشرة، وخلاصات RSS و Atom. */
object Feeds {
    fun m3u(base: String, text: String): List<FeedItem> {
        var title = ""
        val items = mutableListOf<FeedItem>()
        text.lines().map { it.trim().removePrefix("﻿") }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("#EXTINF:")) title = line.substringAfter(',', "").trim()
            else if (!line.startsWith("#")) {
                runCatching { resolveUrl(base, line) }.getOrNull()?.let { url ->
                    if (url.startsWith("http")) items += FeedItem(url, title.ifEmpty { Links.fileName(url) })
                }
                title = ""
            }
        }
        return items.distinctBy { it.url }
    }

    private fun Element.all(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.text(tag: String) = all(tag).firstOrNull()?.textContent?.trim().orEmpty()
    private fun Element.attr(tag: String, name: String) = all(tag).firstOrNull()?.getAttribute(name).orEmpty()

    private fun Element.child(tag: String): Element? {
        val nodes = childNodes
        return (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>().firstOrNull { it.tagName == tag }
    }

    fun parse(bytes: ByteArray): Feed {
        require(!String(bytes.copyOf(minOf(bytes.size, 4000))).contains("<!DOCTYPE", true)) { "DOCTYPE" }
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(bytes)).documentElement
        val channel = root.child("channel") ?: root
        val title = channel.child("title")?.textContent?.trim().orEmpty()
        val image = channel.child("itunes:image")?.getAttribute("href")
            ?: channel.child("image")?.text("url").orEmpty()
        val items = (root.all("entry") + root.all("item")).mapNotNull { e ->
            val videoId = e.text("yt:videoId")
            val url = when {
                videoId.isNotEmpty() -> Links.watchUrl(videoId)
                e.attr("enclosure", "url").isNotEmpty() -> e.attr("enclosure", "url")
                e.attr("media:content", "url").isNotEmpty() -> e.attr("media:content", "url")
                else -> e.all("link").firstOrNull { it.getAttribute("rel") == "enclosure" }?.getAttribute("href").orEmpty()
            }
            if (!url.startsWith("http")) return@mapNotNull null
            FeedItem(
                url, e.text("title").ifEmpty { Links.fileName(url) },
                e.all("author").firstOrNull()?.text("name").orEmpty().ifEmpty { title },
                e.attr("media:thumbnail", "url").ifEmpty { e.attr("itunes:image", "href") },
                e.text("published").ifEmpty { e.text("pubDate") }.take(16),
                clockSeconds(e.text("itunes:duration"))
            )
        }
        return Feed(title, image, items.distinctBy { it.url })
    }
}

/** يقبل الأرقام العربية أيضًا لأن يوتيوب قد يعيدها مع الواجهة العربية. */
private fun latinDigits(s: String) =
    s.map { c -> Character.digit(c, 10).let { if (it >= 0) '0' + it else c } }.joinToString("")

fun clockSeconds(s: String): Long =
    if (s.isBlank()) 0L
    else latinDigits(s).split(':').fold(0L) { acc, p -> acc * 60 + (p.trim().toDoubleOrNull()?.toLong() ?: 0L) }

fun isoSeconds(s: String): Long {
    val m = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""").matchEntire(s) ?: return 0
    val (d, h, min, sec) = m.destructured
    fun n(v: String) = v.toLongOrNull() ?: 0L
    return n(d) * 86400 + n(h) * 3600 + n(min) * 60 + n(sec)
}

fun safeName(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trim('.').take(80).trim().ifEmpty { "video" }

fun fmtBytes(bytes: Long): String {
    if (bytes < 1024) return "${bytes.coerceAtLeast(0)} B"
    var value = bytes / 1024.0
    var unit = 0
    val units = listOf("KB", "MB", "GB", "TB")
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return String.format(Locale.US, "%.1f %s", value, units[unit])
}

fun fmtTime(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

// ---------- الجودات ----------

data class FormatInfo(val height: Int, val video: Boolean, val audio: Boolean, val size: Long)
data class Quality(val height: Int, val size: Long, val merge: Boolean)

/** الدقات المتاحة من الأعلى للأقل. merge يعني أن الصوت منفصل ويُدمج. */
fun videoQualities(formats: List<FormatInfo>): List<Quality> {
    val audio = formats.filter { !it.video && it.audio }.maxOfOrNull { it.size } ?: 0L
    return formats.filter { it.video && it.height > 0 }.groupBy { it.height }.toSortedMap(reverseOrder<Int>()).map { (height, list) ->
        val merge = list.none { it.audio }
        val best = list.maxOf { it.size }
        Quality(height, if (best > 0 && merge) best + audio else best, merge)
    }
}

/** أقرب اختيار متاح: نفسه، وإلا أعلى دقة أقل منه، وإلا أقل دقة. */
fun closestKey(wanted: String, available: List<String>): String {
    if (wanted in available || wanted == "extras") return wanted
    val target = wanted.toIntOrNull() ?: return available.firstOrNull() ?: wanted
    val heights = available.mapNotNull { it.toIntOrNull() }.filter { it > 0 }.sortedDescending()
    return (heights.firstOrNull { it <= target } ?: heights.lastOrNull())?.toString() ?: available.firstOrNull() ?: wanted
}

// ---------- السجلات الأخيرة ----------

fun <T> pushRecent(list: List<T>, item: T, max: Int, same: (T) -> Any): List<T> =
    (listOf(item) + list.filter { same(it) != same(item) }).take(max)

fun relativeTime(then: Long, now: Long, arabic: Boolean): String {
    val minutes = ((now - then) / 60_000).coerceAtLeast(0L)
    if (minutes < 1) return if (arabic) "الآن" else "now"
    val (n, unit) = when {
        minutes < 60 -> minutes to 0
        minutes < 1440 -> minutes / 60 to 1
        else -> minutes / 1440 to 2
    }
    if (!arabic) return "$n ${listOf("min", "h", "d")[unit]} ago"
    val words = listOf(
        listOf("دقيقة", "دقيقتين", "دقائق"), listOf("ساعة", "ساعتين", "ساعات"), listOf("يوم", "يومين", "أيام")
    )[unit]
    return "قبل " + when {
        n == 1L -> words[0]
        n == 2L -> words[1]
        n <= 10L -> "$n ${words[2]}"
        else -> "$n ${words[0]}"
    }
}

// ---------- نتائج بحث يوتيوب (ردّ JSON محوّل إلى Map و List) ----------

private fun Any?.at(vararg path: Any): Any? {
    var node: Any? = this
    for (key in path) {
        val current = node
        node = when {
            key is String && current is Map<*, *> -> current[key]
            key is Int && current is List<*> -> current.getOrNull(key)
            else -> null
        }
    }
    return node
}

private fun Any?.label(): String =
    at("simpleText") as? String ?: at("content") as? String
        ?: (at("runs") as? List<*>)?.joinToString("") { it.at("text") as? String ?: "" } ?: ""

/** يزور كل المفاتيح بالترتيب. إذا أعاد visit قيمة true لا يدخل داخلها. */
private fun walk(node: Any?, visit: (String, Any?) -> Boolean) {
    if (node is Map<*, *>) node.forEach { (key, value) -> if (!visit(key.toString(), value)) walk(value, visit) }
    else if (node is List<*>) node.forEach { walk(it, visit) }
}

private fun find(node: Any?, name: String): Any? {
    var found: Any? = null
    walk(node) { key, value ->
        if (found == null && key == name) found = value
        found != null
    }
    return found
}

private fun lastImage(list: Any?): String {
    val url = (list as? List<*>)?.lastOrNull().at("url") as? String ?: ""
    return if (url.startsWith("//")) "https:$url" else url
}

private fun details(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString(" • ")

private fun videoItem(r: Any?): FeedItem? {
    val id = r.at("videoId") as? String ?: return null
    val title = r.at("title").label().ifEmpty { return null }
    return FeedItem(
        Links.watchUrl(id), title, r.at("ownerText").label().ifEmpty { r.at("longBylineText").label() }, Links.thumb(id),
        details(r.at("shortViewCountText").label(), r.at("publishedTimeText").label()), clockSeconds(r.at("lengthText").label())
    )
}

private fun channelItem(r: Any?): FeedItem? {
    val id = r.at("channelId") as? String ?: return null
    val title = r.at("title").label().ifEmpty { return null }
    return FeedItem(
        "https://www.youtube.com/channel/$id", title, "", lastImage(r.at("thumbnail", "thumbnails")),
        details(r.at("subscriberCountText").label(), r.at("videoCountText").label())
    )
}

private fun playlistItem(r: Any?): FeedItem? {
    val id = r.at("playlistId") as? String ?: return null
    val title = r.at("title").label().ifEmpty { return null }
    val count = r.at("videoCount") as? String ?: ""
    return FeedItem(
        "https://www.youtube.com/playlist?list=$id", title, r.at("shortBylineText").label(),
        lastImage(r.at("thumbnails", 0, "thumbnails")), count
    )
}

/** الشكل الأحدث لعناصر يوتيوب. */
private fun lockupItem(r: Any?, type: String): FeedItem? {
    val id = r.at("contentId") as? String ?: return null
    val kind = r.at("contentType") as? String ?: ""
    val meta = r.at("metadata", "lockupMetadataViewModel")
    val title = meta.at("title").label().ifEmpty { return null }
    val channel = meta.at("metadata", "contentMetadataViewModel", "metadataRows", 0, "metadataParts", 0, "text").label()
    val badge = find(r.at("contentImage"), "thumbnailBadgeViewModel").at("text") as? String ?: ""
    return when {
        type == "playlist" && kind.endsWith("PLAYLIST") && !id.startsWith("RD") -> FeedItem(
            "https://www.youtube.com/playlist?list=$id", title, channel,
            lastImage(find(r.at("contentImage"), "sources")), badge
        )
        type == "video" && kind.endsWith("VIDEO") ->
            FeedItem(Links.watchUrl(id), title, channel, Links.thumb(id), "", clockSeconds(badge))
        else -> null
    }
}

/** type: video أو channel أو playlist. */
fun parseSearch(root: Any?, type: String): List<FeedItem> {
    val items = mutableListOf<FeedItem>()
    walk(root) { key, value ->
        val wanted = key == "${type}Renderer" || (key == "lockupViewModel" && type != "channel")
        if (wanted) {
            val item = when (key) {
                "videoRenderer" -> videoItem(value)
                "channelRenderer" -> channelItem(value)
                "playlistRenderer" -> playlistItem(value)
                else -> lockupItem(value, type)
            }
            if (item != null) items.add(item)
        }
        wanted
    }
    return items.distinctBy { it.url }
}

fun searchContinuation(root: Any?): String? = find(root, "continuationCommand").at("token") as? String

// ---------- الأجزاء والشورتس وصور القنوات ----------

/** يقبل 90 أو 1:30 أو 1.30 أو 1:02:03. */
fun parseClock(text: String): Long? {
    val parts = latinDigits(text.trim()).replace('.', ':').split(':')
    if (parts.size > 3) return null
    val numbers = parts.map { p -> p.toLongOrNull()?.takeIf { it >= 0 } ?: return null }
    if (numbers.drop(1).any { it > 59 }) return null
    return numbers.fold(0L) { total, n -> total * 60 + n }
}

/** "بداية-نهاية" بالثواني، أو null إن كان المدى غير صالح. الفراغ يعني أول أو آخر الفيديو. */
fun cutRange(from: String, to: String, duration: Long): String? {
    val start = if (from.isBlank()) 0L else parseClock(from) ?: return null
    val end = if (to.isBlank()) duration else parseClock(to) ?: return null
    if (end <= start || (duration > 0 && end > duration)) return null
    return "$start-$end"
}

/** لاحقة اسم الملف للجزء المقصوص. */
fun cutLabel(range: String): String =
    "[" + range.split('-').joinToString("-") { fmtTime(it.toLongOrNull() ?: 0L).replace(':', '.') } + "]"

/** فيديو طولي أو مربع لا يتجاوز ثلاث دقائق. */
fun isShort(width: Int, height: Int, durationMs: Long) = width > 0 && height >= width && durationMs in 1L..183_000L

fun channelIdIn(html: String): String? = Regex(""""channelId":"(UC[A-Za-z0-9_-]+)"""").find(html)?.groupValues?.get(1)

/** صورة القناة من وسم og:image في صفحتها. */
fun channelAvatarUrl(html: String): String? =
    Regex("""<meta property="og:image" content="(https://[^"]+)"""").find(html)?.groupValues?.get(1)?.replace("=s900-", "=s240-")

/** صيغة اسم الملف: title عنوان فقط، channel قناة + عنوان، date تاريخ الرفع + عنوان. */
fun fileLabel(format: String, title: String, channel: String, uploadDate: String): String = when (format) {
    "channel" -> if (channel.isBlank()) title else "$channel - $title"
    "date" -> if (uploadDate.length == 8 && uploadDate.all { it.isDigit() })
        "${uploadDate.take(4)}-${uploadDate.substring(4, 6)}-${uploadDate.substring(6)} $title" else title
    else -> title
}

data class Chapter(val startMs: Long, val title: String)

private val CHAPTER_LINE = Regex("""^\s*[\(\[]?((?:\d{1,2}:)?\d{1,2}:\d{2})[\)\]]?\s*[-–—:|.]?\s*(.*)$""")

/** فصول الفيديو من الوصف بنفس قواعد يوتيوب: أولها 0:00، ثلاثة على الأقل، وبين كل فصلين 10 ثوانٍ فأكثر. */
fun parseChapters(description: String, durationMs: Long): List<Chapter> {
    val found = description.lines().mapNotNull { line ->
        val m = CHAPTER_LINE.matchEntire(line) ?: return@mapNotNull null
        val start = parseClock(m.groupValues[1]) ?: return@mapNotNull null
        start * 1000 to m.groupValues[2].trim()
    }
    if (found.size < 3 || found.first().first != 0L) return emptyList()
    val chapters = mutableListOf<Chapter>()
    for ((start, title) in found) {
        if (durationMs > 0 && start >= durationMs) break
        if (chapters.isNotEmpty() && start - chapters.last().startMs < 10_000) return emptyList()
        chapters += Chapter(start, title.ifEmpty { "${chapters.size + 1}" })
    }
    return if (chapters.size >= 3) chapters else emptyList()
}

/** رقم الفصل الذي يقع فيه الموضع، أو -1 إن لم توجد فصول. */
fun chapterIndex(chapters: List<Chapter>, positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs }

/** نسبة المشاهدة بين 0 و 1. */
fun watchFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

const val WATCHED_FROM = 0.95f

/** يحسب مدى سحب الصوت أو السطوع حسب الحساسية (low/normal/high). */
fun gestureFactor(sensitivity: String) = when (sensitivity) {
    "low" -> 0.6f
    "high" -> 1.6f
    else -> 1f
}

/** يبدأ من الأول إذا كان الفيديو قد انتهى تقريبًا. */
fun resumeAt(positionMs: Long, durationMs: Long): Long =
    if (durationMs > 0 && positionMs > durationMs - 5000) 0L else positionMs

/** يقسم الملفات (بالترتيب) إلى أجزاء لا يزيد مجموع كل جزء عن الحد؛ والملف الأكبر من الحد يأخذ جزءًا وحده. */
fun splitBySize(sizes: List<Long>, limit: Long): List<List<Int>> {
    val parts = mutableListOf<MutableList<Int>>()
    var sum = 0L
    sizes.forEachIndexed { i, size ->
        if (parts.isEmpty() || (sum + size > limit && parts.last().isNotEmpty())) {
            parts += mutableListOf<Int>()
            sum = 0L
        }
        parts.last() += i
        sum += size
    }
    return parts
}

// ---------- القص بمؤشرين، ترتيب المقترحات، الإرسال المباشر ----------

/** ساعات ودقائق وثوانٍ من عدد ثوانٍ كلي. */
fun secondsToHms(total: Long): Triple<Long, Long, Long> {
    val s = total.coerceAtLeast(0)
    return Triple(s / 3600, s / 60 % 60, s % 60)
}

fun hmsToSeconds(hours: Long, minutes: Long, seconds: Long): Long = hours * 3600 + minutes * 60 + seconds

/**
 * المقاطع التي تبقى بعد القص. الاحتفاظ بالجزء المحدد يعطي مقطعًا واحدًا،
 * وحذف الجزء المحدد يعطي ما قبله وما بعده. النهاية Long.MAX_VALUE تعني حتى آخر الفيديو.
 */
fun keepSegments(startSec: Long, endSec: Long, totalSec: Long, remove: Boolean): List<Pair<Long, Long>> {
    if (startSec < 0 || endSec <= startSec) return emptyList()
    val end = if (totalSec > 0) minOf(endSec, totalSec) else endSec
    if (end <= startSec) return emptyList()
    if (!remove) return listOf(startSec to end)
    val out = mutableListOf<Pair<Long, Long>>()
    if (startSec > 0) out += 0L to startSec
    if (totalSec <= 0 || end < totalSec) out += end to Long.MAX_VALUE
    return out
}

/** الفيديو المحدد أولًا، ثم باقي فيديوهات قناته بترتيبها، ثم بقية القائمة بترتيبها. */
fun <T> orderByChannel(items: List<T>, first: T, channelOf: (T) -> String): List<T> {
    val channel = channelOf(first)
    val rest = items.filter { it != first }
    val same = if (channel.isBlank()) emptyList() else rest.filter { channelOf(it) == channel }
    return listOf(first) + same + rest.filter { it !in same }
}

/** نسبة صندوق الفيديو في صفحة المشاهدة: 16:9 على الأقل، والعريض جدًا بنسبته حتى لا تظهر أشرطة سوداء. */
fun watchAspect(width: Int, height: Int): Float =
    if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(16f / 9f, 2.4f) else 16f / 9f

/** معامل تكبير أزرار المشغّل حسب أصغر بُعد لمنطقة الفيديو بالـ dp (360 = الحجم الأساسي). */
fun controlScale(minSideDp: Float): Float = (minSideDp / 360f).coerceIn(0.75f, 1.5f)

/** عنوان الاستقبال اليدوي: «192.168.1.5:41234». */
fun parseHostPort(text: String): Pair<String, Int>? {
    val clean = text.trim()
    val host = clean.substringBeforeLast(':', "")
    val port = clean.substringAfterLast(':', "").toIntOrNull() ?: return null
    val octets = host.split('.')
    if (octets.size != 4 || octets.any { (it.toIntOrNull() ?: -1) !in 0..255 }) return null
    return if (port in 1024..65535) host to port else null
}

/** هل العنوان من الشبكة المحلية؟ الإرسال المباشر يقبل الأجهزة القريبة فقط. */
fun isPrivateIpv4(host: String): Boolean {
    val o = host.split('.').mapNotNull { it.toIntOrNull() }
    if (o.size != 4) return false
    return o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168) || (o[0] == 169 && o[1] == 254) || o[0] == 127
}

// ---------- استرجاع المكتبة من المجلد ----------

val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "avi", "ts")
val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "opus", "aac", "ogg", "oga", "wav", "flac")
val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

/** ملف البيانات المرافق لكل فيديو: «اسم الفيديو.mp4.osama.json». */
const val META_SUFFIX = ".osama.json"

/** صورة القناة داخل مجلدها (مخفية فلا تظهر في المعرض). */
const val AVATAR_NAME = ".channel.jpg"

/** نسخة احتياطية تلقائية داخل مجلد المكتبة نفسه. */
const val BACKUP_NAME = "OSAMA-backup.zip"

/** ملف داخل مجلد المكتبة؛ path نسبي من جذر المكتبة وينتهي باسم الملف. */
data class LibFile(val path: List<String>, val size: Long = 0, val modified: Long = 0) {
    val name get() = path.last()
    val folder get() = path.dropLast(1)
}

/** فيديو أو صوت مع غلافه وملف بياناته إن وُجدا. */
class LibGroup(val media: LibFile, val cover: LibFile?, val meta: LibFile?)

fun extensionOf(name: String) = name.substringAfterLast('.', "").lowercase()

fun baseOf(name: String) = name.substringBeforeLast('.')

/** يربط كل ملف وسائط بغلافه (نفس الاسم بلا امتداد) وببياناته (اسم الملف + .osama.json). */
fun groupLibrary(files: List<LibFile>): List<LibGroup> {
    val visible = files.filter { f -> f.path.isNotEmpty() && f.folder.none { it.startsWith(".") } }
    val covers = HashMap<String, LibFile>()
    val metas = HashMap<String, LibFile>()
    for (f in visible) {
        val folder = f.folder.joinToString("/").lowercase()
        if (f.name.endsWith(META_SUFFIX, ignoreCase = true)) metas["$folder|" + f.name.dropLast(META_SUFFIX.length).lowercase()] = f
        else if (!f.name.startsWith(".") && extensionOf(f.name) in IMAGE_EXTENSIONS) covers.putIfAbsent("$folder|" + baseOf(f.name).lowercase(), f)
    }
    return visible
        .filter { !it.name.startsWith(".") && extensionOf(it.name).let { e -> e in VIDEO_EXTENSIONS || e in AUDIO_EXTENSIONS } }
        .map { f ->
            val folder = f.folder.joinToString("/").lowercase()
            LibGroup(f, covers["$folder|" + baseOf(f.name).lowercase()], metas["$folder|" + f.name.lowercase()])
        }
        .sortedBy { it.media.path.joinToString("/").lowercase() }
}

/** اسم القناة من ملف صورتها (اسم مجلد القناة)، أو null إن لم يكن ملف صورة قناة. */
fun avatarChannel(file: LibFile): String? =
    if (file.name == AVATAR_NAME && file.folder.isNotEmpty() && file.folder.none { it.startsWith(".") }) file.folder.last() else null

/** يخمّن القناة وقائمة التشغيل من مسار المجلد عند غياب ملف البيانات. */
fun guessFromPath(folder: List<String>): Pair<String, String> {
    val first = folder.firstOrNull().orEmpty()
    return when {
        folder.isEmpty() -> "" to ""
        first.equals("Download", true) -> folder.getOrElse(1) { "" } to folder.getOrElse(2) { "" }
        first.equals("Search", true) || first.equals("Imported", true) -> "" to ""
        else -> first to folder.getOrElse(1) { "" }
    }
}

private fun normalTitle(title: String) = title.lowercase().replace(Regex("\\s+"), " ").trim()

/** هوية الفيديو لكشف التكرار: معرّف يوتيوب مع الدقة، وإلا العنوان مع الحجم. */
fun identityKey(originalUrl: String, title: String, sizeBytes: Long, height: Int): String {
    val id = Links.videoId(originalUrl)
    return if (id != null) "yt:$id:$height" else "t:${normalTitle(title)}:$sizeBytes:$height"
}

/** مفتاح بديل من اسم الملف والحجم، يطابق ملفات بلا بيانات. */
fun fileKey(baseName: String, sizeBytes: Long) = "f:${baseName.lowercase()}:$sizeBytes"

// ---------- رسائل الأخطاء بالعربية ----------

private class ErrorRule(val pattern: Regex, val ar: String, val en: String)

private fun rule(pattern: String, ar: String, en: String) = ErrorRule(Regex(pattern, RegexOption.IGNORE_CASE), ar, en)

private val errorRules = listOf(
    rule("no space left|enospc|not enough free space|disk full|المساحة الفارغة",
        "مساحة التخزين ممتلئة. احذف بعض الملفات أو غيّر مكان المكتبة ثم أعد المحاولة.",
        "Storage is full. Free some space or change the library folder, then retry."),
    rule("sign in to confirm|not a bot|login required|please sign in|use --cookies|cookies",
        "يوتيوب يطلب تسجيل الدخول أو التحقق من أنك لست روبوتًا لهذا الفيديو. التطبيق لا يدعم المحتوى الذي يتطلب حسابًا، جرّب لاحقًا أو من شبكة أخرى بعد تحديث المحرك.",
        "YouTube asks to sign in or verify you are not a bot. Content that needs an account is not supported; try later, on another network, after updating the engine."),
    rule("private video", "الفيديو خاص ولا يمكن تنزيله.", "This video is private and cannot be downloaded."),
    rule("members-only|members only|join this channel", "الفيديو للأعضاء المشتركين في القناة فقط، وهو غير مدعوم.", "Members-only video; not supported."),
    rule("age-restricted|confirm your age|inappropriate for some users",
        "الفيديو مقيّد بالعمر ويتطلب تسجيل الدخول، وهو غير مدعوم.", "Age-restricted video that needs sign-in; not supported."),
    rule("not available in your country|blocked it in your country|geo.?restrict|uploader has not made this video available",
        "الفيديو غير متاح في بلدك.", "This video is not available in your country."),
    rule("live event|will begin in|premieres in|is_live|this live stream|live stream recording",
        "الفيديو بث مباشر أو عرض أول لم ينتهِ بعد. جرّب بعد انتهائه.", "This is a live stream or premiere that has not finished yet."),
    rule("video unavailable|has been removed|no longer available|terminated|copyright|does not exist|this video is not available|been deleted",
        "الفيديو غير متاح: محذوف أو محجوب أو بسبب حقوق النشر.", "The video is unavailable: removed, blocked or copyright-claimed."),
    rule("http error 429|too many requests|rate.?limit",
        "طلبات كثيرة من نفس الشبكة فرفض الخادم مؤقتًا. انتظر بضع دقائق ثم أعد المحاولة.", "Too many requests from this network. Wait a few minutes and retry."),
    rule("http error 403|forbidden",
        "رفض الخادم الطلب (403). حدّث محرك التنزيل من الإعدادات ثم أعد المحاولة.", "The server refused the request (403). Update the download engine in Settings and retry."),
    rule("http error 404|404 not found", "الرابط لم يعد موجودًا (404).", "The link no longer exists (404)."),
    rule("http error 5\\d\\d|service unavailable|bad gateway|gateway time-?out",
        "الخادم يواجه مشكلة مؤقتة. أعد المحاولة بعد قليل.", "The server has a temporary problem. Retry shortly."),
    rule("requested format is not available|no video formats|format .* not available|no such format",
        "الجودة المطلوبة غير متاحة لهذا الفيديو. اختر جودة أخرى.", "The requested quality is unavailable for this video. Pick another one."),
    rule("ffmpeg|postprocess|merger|merging", "فشل دمج الصوت مع الفيديو أو تحويله (FFmpeg). أعد المحاولة أو اختر جودة أخرى.",
        "Merging or converting with FFmpeg failed. Retry or pick another quality."),
    rule("unsupported url|not a valid url|invalid url|no url found", "الرابط غير مدعوم أو غير صحيح.", "The link is unsupported or invalid."),
    rule("permission denied|eacces|read-only file|securityexception|access denied|not permitted|لا يوجد إذن",
        "لا يوجد إذن للكتابة في مجلد المكتبة. اختر المجلد من جديد من الإعدادات.", "No permission to write to the library folder. Choose the folder again in Settings."),
    rule("unable to resolve host|unknownhost|failed to resolve|name or service not known|network is unreachable|no address associated|connection refused|connect timed out|sockettimeout|timed out|timeout|connection reset|software caused connection abort|broken pipe|connectexception|sslexception|ssl handshake|unable to download|unexpected end of stream|transporterror|no internet|\\bdns\\b",
        "تعذر الاتصال بالإنترنت أو أن الاتصال ضعيف أو انقطع. تحقق من الشبكة ثم أعد المحاولة.", "Could not reach the internet, or the connection is weak or dropped. Check the network and retry."),
    rule("unable to extract|extractor|nsig|signature|player response|sabr|js player",
        "يوتيوب غيّر طريقة العرض والمحرك القديم لا يفهمها. حدّث محرك التنزيل من الإعدادات.", "YouTube changed its player and the engine is outdated. Update the engine in Settings."),
    rule("out of memory|outofmemory", "ذاكرة الجهاز لا تكفي لهذه العملية. أغلق تطبيقات أخرى وأعد المحاولة.", "Not enough device memory. Close other apps and retry."),
    rule("cancel", "أُلغيت العملية.", "The operation was cancelled.")
)

/** سبب الخطأ بلغة مفهومة بدل نص تقني؛ يضيف السطر التقني الأول للخطأ غير المعروف ليسهل البحث عنه. */
fun explainError(raw: String?, arabic: Boolean = true): String {
    val text = raw.orEmpty().trim()
    if (text.isEmpty()) return if (arabic) "حدث خطأ غير معروف. أعد المحاولة." else "Unknown error. Please retry."
    val found = errorRules.firstOrNull { it.pattern.containsMatchIn(text) }
    if (found != null) return if (arabic) found.ar else found.en
    val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(160)
    return if (arabic) "تعذر إكمال العملية. السبب التقني: $line" else "The operation failed. Technical reason: $line"
}

/** سبب فشل التشغيل من اسم رمز خطأ Media3 (مثل ERROR_CODE_DECODER_INIT_FAILED). */
fun explainPlayerError(codeName: String, message: String?, arabic: Boolean = true): String {
    val code = codeName.uppercase()
    val reason = when {
        "DECODER" in code || "DECODING" in code ->
            "جهازك لا يستطيع فك ترميز هذا الفيديو، وغالبًا لأن دقته أو ترميزه عالٍ (مثل 4K بترميز VP9 أو AV1). يمكنك استبداله بنسخة 1080p." to
                "Your device cannot decode this video, usually because the resolution or codec is too demanding (e.g. 4K VP9/AV1). You can replace it with a 1080p copy."
        "FILE_NOT_FOUND" in code || "NO_PERMISSION" in code || "READ_POSITION" in code || code.startsWith("ERROR_CODE_IO") ->
            "تعذر قراءة الملف: ربما حُذف أو نُقل، أو انتهت صلاحية الوصول للمجلد. اختر مجلد المكتبة من جديد أو أعد فحص المجلد." to
                "The file could not be read: it may be deleted or moved, or folder access expired. Choose the library folder again or rescan it."
        "PARSING" in code || "CONTAINER" in code ->
            "ملف الفيديو تالف أو غير مكتمل التنزيل." to "The video file is damaged or incomplete."
        "AUDIO_TRACK" in code -> "فشل تشغيل الصوت على هذا الجهاز." to "Audio playback failed on this device."
        "BEHIND_LIVE" in code || "TIMEOUT" in code -> "انتهت مهلة التشغيل. أعد المحاولة." to "Playback timed out. Retry."
        else -> null
    }
    if (reason != null) return if (arabic) reason.first else reason.second
    return explainError(message ?: codeName, arabic)
}

/** خطة التقسيم: limit = null يعني ملفًا واحدًا. */
fun planParts(sizes: List<Long>, limit: Long?): List<List<Int>> =
    if (limit == null) listOf(sizes.indices.toList()).filter { it.isNotEmpty() } else splitBySize(sizes, limit)

/** حد ZIP الآمن في أندرويد لملف واحد. */
const val ZIP_SINGLE_LIMIT = 3_900_000_000L

/** جزء من نص: إما نص عادي (link = null) أو رابط قابل للفتح. */
data class TextPart(val text: String, val link: String? = null)

private val LINK_REGEX = Regex("""(?:https?://|www\.)[^\s<>"'«»]+""", RegexOption.IGNORE_CASE)
private const val LINK_TAIL = ".,;:!?)]}،؛؟…'\""

/** يقسّم النص إلى أجزاء عادية وروابط (http/https/www) لعرض الروابط بلون مختلف وفتحها عند الضغط. */
fun splitLinks(text: String): List<TextPart> {
    val parts = mutableListOf<TextPart>()
    var last = 0
    for (match in LINK_REGEX.findAll(text)) {
        var end = match.range.last + 1
        while (end > match.range.first && text[end - 1] in LINK_TAIL) end--
        val raw = text.substring(match.range.first, end)
        if (raw.length < 4 || raw.endsWith("://") || raw.equals("www.", true)) continue
        if (match.range.first > last) parts += TextPart(text.substring(last, match.range.first))
        val link = if (raw.startsWith("www.", true)) "https://$raw" else raw
        parts += TextPart(raw, link)
        last = end
    }
    if (last < text.length) parts += TextPart(text.substring(last))
    return parts
}

/** يقيّد سرعة التشغيل بين 0.1 و 4 ويقرّبها لأقرب 0.05. */
fun clampSpeed(value: Float): Float = (Math.round(value.coerceIn(0.1f, 4f) * 20f) / 20f).coerceIn(0.1f, 4f)

/** حماية اللمس العرضي: لا تُفتح البطاقة أثناء التمرير أو بعده مباشرة. guardMs = 0 يعني بلا حماية. */
fun tapAllowed(scrolling: Boolean, sinceScrollEndMs: Long, guardMs: Long): Boolean =
    guardMs <= 0L || (!scrolling && sinceScrollEndMs >= guardMs)

/** مدة الحماية بالمللي ثانية من قيمة الإعداد (off / normal / strong). */
fun tapGuardMs(setting: String): Long = when (setting) {
    "off" -> 0L
    "strong" -> 700L
    else -> 300L
}

/** التبويب الهدف عند السحب الجانبي (0..last)، أو null إن لم يتجاوز السحب العتبة أو لا يوجد تبويب بعده. */
fun swipeTarget(tab: Int, dx: Float, rtl: Boolean, thresholdPx: Float, last: Int = 3): Int? {
    if (kotlin.math.abs(dx) < thresholdPx || tab !in 0..last) return null
    val next = if ((dx > 0f) == rtl) tab + 1 else tab - 1
    return next.takeIf { it in 0..last }
}

/** هل النقطة (x، y) داخل المستطيل؟ تُستعمل لتحديد البطاقة تحت الإصبع. */
fun pointInRect(x: Float, y: Float, left: Int, top: Int, width: Int, height: Int): Boolean =
    x >= left && x < left + width && y >= top && y < top + height

/** نقطة بدء المعاينة المتحركة: خُمس الفيديو إن كان طويلًا، وإلا من البداية. */
fun previewStartMs(durationMs: Long): Long = if (durationMs > 20_000L) durationMs / 5 else 0L

/** معامل حجم عناصر الواجهة من إعداد (small / normal / large / xl). */
fun uiSize(key: String): Float = when (key) {
    "small" -> 0.8f
    "large" -> 1.25f
    "xl" -> 1.5f
    else -> 1f
}

/** مقياس أزرار المشغّل بعد إعداد المستخدم، بحيث لا تتجاوز ارتفاع الفيديو المتاح (heightDp). */
fun playerControlScale(baseScale: Float, key: String, heightDp: Float): Float =
    (baseScale * uiSize(key)).coerceAtMost((heightDp / 170f).coerceAtLeast(0.75f)).coerceAtLeast(0.6f)

/** أكبر مربع في منتصف صورة عرضها w وارتفاعها h: [اليسار، الأعلى، الضلع]. */
fun squareCrop(w: Int, h: Int): IntArray {
    val side = minOf(w, h).coerceAtLeast(1)
    return intArrayOf((w - side) / 2, (h - side) / 2, side)
}

/** أصغر معامل أُسّ اثنين يُبقي أصغر ضلع بعد التصغير ≥ target (لفك ترميز صورة كبيرة دون استهلاك ذاكرة). */
fun sampleSizeFor(w: Int, h: Int, target: Int): Int {
    var s = 1
    val m = minOf(w, h)
    while (m / (s * 2) >= target) s *= 2
    return s
}

// ---------- ترتيب المكتبة المحفوظ ----------

/** مفاتيح الترتيب المحفوظة في الإعدادات (لا يُحفظ SQL أبدًا). */
val LIB_SORTS = listOf(
    "added_desc", "added_asc", "watched_desc", "plays_desc", "views_desc", "pub_desc", "pub_asc",
    "title", "dur_desc", "dur_asc", "size_desc", "size_asc"
)

fun sortKeyOrDefault(key: String) = if (key in LIB_SORTS) key else "added_desc"

fun sortSql(key: String): String = when (key) {
    "added_asc" -> "v.addedAt ASC"
    // آخر ما شاهدته أنت (من سجل المشاهدة)، وما لم يُشاهد في الآخر
    "watched_desc" -> "COALESCE((SELECT h.watchedAt FROM history h WHERE h.uri = v.uri), 0) DESC, v.addedAt DESC"
    // الأكثر تشغيلًا في هذا التطبيق
    "plays_desc" -> "v.plays DESC, v.addedAt DESC"
    // الأعلى مشاهدة على يوتيوب وقت التنزيل
    "views_desc" -> "v.views DESC, v.addedAt DESC"
    // تاريخ نشر الفيديو الأصلي، والمجهول في الآخر
    "pub_desc" -> "(v.publishedAt = 0) ASC, v.publishedAt DESC, v.addedAt DESC"
    "pub_asc" -> "(v.publishedAt = 0) ASC, v.publishedAt ASC, v.addedAt ASC"
    "title" -> "v.title COLLATE NOCASE ASC"
    "dur_desc" -> "v.durationMs DESC"
    "dur_asc" -> "v.durationMs ASC"
    "size_desc" -> "v.sizeBytes DESC"
    "size_asc" -> "v.sizeBytes ASC"
    else -> "v.addedAt DESC"
}

/** هل تأتي صورة الفيديو أولًا في الصف؟ side: auto (الافتراضي) أو right أو left بالاتجاه الفعلي على الشاشة. */
fun thumbFirst(side: String, rtl: Boolean): Boolean = when (side) {
    "right" -> rtl
    "left" -> !rtl
    else -> true
}

// ---------- تاريخ النشر والمشاهدات ----------

/** يحوّل upload_date من yt-dlp (مثل 20240131) إلى مللي ثانية UTC، أو 0 إن لم يصح. */
fun parseUploadDate(text: String): Long {
    if (text.length != 8 || !text.all { it.isDigit() }) return 0L
    val year = text.take(4).toInt()
    val month = text.substring(4, 6).toInt()
    val day = text.substring(6).toInt()
    if (year !in 1990..2200 || month !in 1..12 || day !in 1..31) return 0L
    val calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
    calendar.clear()
    calendar.set(year, month - 1, day, 0, 0, 0)
    return calendar.timeInMillis
}

/** 1250 → 1.2K، 3400000 → 3.4M. */
fun shortCount(n: Long): String = when {
    n < 1_000 -> "$n"
    n < 1_000_000 -> trimDot(n / 1_000.0) + "K"
    n < 1_000_000_000 -> trimDot(n / 1_000_000.0) + "M"
    else -> trimDot(n / 1_000_000_000.0) + "B"
}

private fun trimDot(v: Double): String = String.format(java.util.Locale.US, "%.1f", Math.floor(v * 10) / 10).removeSuffix(".0")

// ---------- لغات الصوت والترجمة ----------

private val langRegex = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?")

/** "ar, en" → [ar, en] بلا تكرار، وأي قيمة غير صالحة تُتجاهل (تمنع حقن خيارات في الأمر). */
fun cleanLangList(raw: String): List<String> =
    raw.split(',', '،', ' ').map { it.trim() }.filter { langRegex.matches(it) }.map { it.lowercase() }.distinct()

/**
 * صيغة yt-dlp للفيديو مع مسارات صوت بلغات إضافية (الدبلجة). إن لم تتوفر اللغات تعود للصيغة العادية.
 * langs فارغة = الصيغة العادية.
 */
fun formatWithAudioLangs(height: Int, langs: List<String>): String {
    val base = formatSelector(height)
    if (langs.isEmpty()) return base
    val video = if (height > 0) "bv*[height<=$height]" else "bv*"
    val all = langs.joinToString("") { "+ba[language^=$it]" }
    val parts = mutableListOf("$video$all")
    if (langs.size > 1) langs.forEach { parts += "$video+ba[language^=$it]" }
    parts += base
    return parts.joinToString("/")
}

class SubFile(val name: String, val language: String, val vtt: Boolean)

/** ملفات الترجمة بجانب الفيديو من أسماء الملفات المجاورة؛ العربية أولًا. */
fun subtitleFilesFor(videoFileName: String, siblings: List<String>): List<SubFile> {
    val base = videoFileName.substringBeforeLast('.')
    return siblings.filter { it.startsWith("$base.") && it.substringAfterLast('.').lowercase() in setOf("srt", "vtt") }
        .map {
            val stem = it.substringBeforeLast('.')
            SubFile(it, stem.substringAfterLast('.').ifEmpty { "und" }, it.substringAfterLast('.').equals("vtt", true))
        }
        .sortedWith(compareByDescending<SubFile> { it.language.startsWith("ar") }.thenBy { it.name })
}

/** طريقة فتح فيديو من «فيديوهات أخرى» تحت المشغّل: tap ضغطة، double ضغطتان، long ضغط مطوّل. */
fun suggestionGesture(setting: String) = when (setting) {
    "tap", "double", "long" -> setting
    else -> "double"
}

private val languageNames = mapOf(
    "ar" to "العربية", "en" to "English", "fr" to "Français", "es" to "Español", "de" to "Deutsch", "tr" to "Türkçe",
    "ru" to "Русский", "pt" to "Português", "it" to "Italiano", "hi" to "हिन्दी", "ur" to "اردو", "fa" to "فارسی",
    "id" to "Indonesia", "ja" to "日本語", "ko" to "한국어", "zh" to "中文"
)

/** اسم لغة مقروء من رمزها، وإن لم يُعرف يُعاد الرمز نفسه. */
fun languageName(code: String): String {
    val base = code.substringBefore('-').lowercase()
    val name = languageNames[base] ?: return code
    return if (code.contains('-')) "$name (${code.substringAfter('-')})" else name
}

/** لغات اختيرت لهذا الفيديو في خيارات التنزيل (مثل al:ar+en)؛ null إن لم تُحدَّد فتُستخدم الإعدادات العامة. */
fun extraLangs(extras: Set<String>, key: String): List<String>? =
    extras.firstOrNull { it.startsWith("$key:") }?.substringAfter(':')?.replace('+', ',')?.let { cleanLangList(it) }

fun langToken(key: String, langs: List<String>) = "$key:" + langs.joinToString("+")

private val sideExtensions = setOf("vtt", "srt", "ttml", "srv1", "srv2", "srv3", "json3", "json", "jpg", "jpeg", "png", "webp", "ass", "lrc")

/** سطر تنزيل لملف جانبي (ترجمة أو غلاف) لا يُعد مرحلة من مراحل الفيديو. */
fun isSideDownload(line: String): Boolean = line.trim().substringAfterLast('.').lowercase() in sideExtensions

/** الغلاف الملتقط من لقطة فيديو (جودته أقل) يبدأ اسمه بـ frame- ويُستبدل بغلاف يوتيوب الأصلي عند توفر الإنترنت. */
fun isFrameCover(path: String): Boolean = path.substringAfterLast('/').startsWith("frame-")

// ---------- النسخة الكاملة ----------
private val FULL_PART = Regex("""^OSAMA-Full-(\d{8}-\d{4})-part-(\d+)-of-(\d+)\.zip$""")
private val FULL_DATA = Regex("""^OSAMA-Full-(\d{8}-\d{4})-data\.zip$""")

/** أحدث نسخة كاملة بين أسماء ملفات مجلد: ملف البيانات (إن وُجد) والأجزاء مرتبة بأرقامها، وأرقام الأجزاء الناقصة. */
class FullSet(val stamp: String, val data: String?, val parts: List<String>, val expected: Int, val missing: List<Int>)

fun findFullBackup(names: List<String>): FullSet? {
    val stamps = names.mapNotNull { (FULL_PART.find(it) ?: FULL_DATA.find(it))?.groupValues?.get(1) }
    val stamp = stamps.maxOrNull() ?: return null
    val numbered = names.mapNotNull { name -> FULL_PART.find(name)?.takeIf { it.groupValues[1] == stamp }?.let { name to it } }
        .sortedBy { it.second.groupValues[2].toInt() }
    val expected = numbered.firstOrNull()?.second?.groupValues?.get(3)?.toInt() ?: 0
    val have = numbered.map { it.second.groupValues[2].toInt() }.toSet()
    val data = names.firstOrNull { FULL_DATA.find(it)?.groupValues?.get(1) == stamp }
    return FullSet(stamp, data, numbered.map { it.first }, expected, (1..expected).filter { it !in have })
}

/** الجودة الافتراضية: للشورتس جودتها الخاصة إن اختيرت، وإلا نفس جودة الفيديو العادي. */
fun defaultQualityKey(short: Boolean, normal: String, shorts: String): String =
    if (short && shorts.isNotBlank()) shorts else normal

/** أول حرف من الاسم (يدعم الإيموجي) للدائرة الصغيرة. */
fun avatarLetter(name: String): String {
    val clean = name.trim().removePrefix("@").trim()
    if (clean.isEmpty()) return "?"
    return String(Character.toChars(clean.codePointAt(0))).uppercase()
}
