package com.osama.downloader

import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** key: 0 أفضل جودة، أو ارتفاع مثل 720، أو m4a / mp3 للصوت فقط. */
data class Option(val label: String, val key: String, val size: Long = 0)

data class LinkInfo(
    val url: String, val title: String, val channel: String, val thumbnail: String,
    val description: String, val seconds: Long, val options: List<Option>
)

fun isAudioKey(key: String) = key == "m4a" || key == "mp3"

fun qualityName(key: String) = when (key) {
    "0" -> t("أفضل جودة", "Best quality")
    "m4a" -> t("صوت M4A", "Audio M4A")
    "mp3" -> t("صوت MP3", "Audio MP3")
    "extras" -> t("ملفات فقط", "Extras only")
    else -> "${key}p"
}

val qualityKeys = listOf("0", "2160", "1440", "1080", "720", "480", "360", "240", "144", "m4a", "mp3")

/** كل الاختيارات القياسية، تُعرض فورًا ريثما تصل الجودات الفعلية. */
fun standardOptions() = qualityKeys.map { Option(qualityName(it), it) }

fun buildOptions(formats: List<FormatInfo>): List<Option> {
    val video = videoQualities(formats)
    val audioSize = formats.filter { !it.video && it.audio }.maxOfOrNull { it.size } ?: 0L
    val options = mutableListOf(Option(if (video.isEmpty()) t("الملف الأصلي", "Original") else qualityName("0"), "0"))
    video.forEach { q ->
        val note = if (q.merge) t(" • مع دمج الصوت", " • audio merged") else ""
        options.add(Option("${q.height}p$note", "${q.height}", q.size))
    }
    if (formats.any { it.audio || it.video }) {
        options.add(Option(qualityName("m4a"), "m4a", audioSize))
        options.add(Option(qualityName("mp3"), "mp3"))
    }
    return options
}

fun JSONObject.str(name: String): String = if (isNull(name)) "" else optString(name)

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** غلاف محرك yt-dlp و FFmpeg. كل الدوال حاجبة وتُستدعى في الخلفية. */
object Engine {
    @Volatile private var ready = false

    @Synchronized
    fun init() {
        if (ready) return
        YoutubeDL.getInstance().init(Repo.app)
        FFmpeg.getInstance().init(Repo.app)
        ready = true
    }

    /** يحدّث المحرك قبل أول استخدام لأن النسخة المدمجة قد لا تعمل مع يوتيوب. */
    @Synchronized
    fun prepare() {
        init()
        if (Repo.get("lastUpdate", "").isEmpty() && Net.online(Repo.app)) {
            try {
                runBlocking { update() }
            } catch (e: Exception) {
                Repo.log("engine update: ${e.message}")
            }
        }
    }

    /** يوتيوب يحتاج مشغل JavaScript: نمرر QuickJS المرفق بالمكتبة إلى yt-dlp المحدّث. */
    fun configure(request: YoutubeDLRequest) {
        // بدون هذا تُعاد تهيئة مشغل يوتيوب في كل مرة (المكتبة تعطّل الكاش افتراضيًا)
        request.addOption("--cache-dir", File(Repo.app.cacheDir, "yt-dlp").absolutePath)
        if (Repo.get("lastUpdate", "").isEmpty()) return
        val runtime = listOf("libqjs-cli.so", "libqjs.so")
            .map { File(Repo.app.applicationInfo.nativeLibraryDir, it) }
            .firstOrNull { it.exists() }
        if (runtime == null) Repo.log("QuickJS not found")
        else request.addOption("--js-runtimes", "quickjs:${runtime.absolutePath}")
    }

    suspend fun update() {
        init()
        YoutubeDL.getInstance().updateYoutubeDL(Repo.app, YoutubeDL.UpdateChannel.STABLE)
        Repo.set("lastUpdate", System.currentTimeMillis().toString())
    }

    fun version(): String = YoutubeDL.getInstance().version(Repo.app) ?: t("المدمج", "bundled")

    /** سبب الخطأ بالعربية (أو الإنجليزية) لعرضه للمستخدم بدل النص التقني. */
    fun reason(e: Throwable): String = explainError(message(e), Repo.get("lang", "ar") == "ar")

    /** رسالة الخطأ المختصرة من خرج yt-dlp. */
    fun message(e: Throwable): String {
        val text = e.message.orEmpty()
        return text.lines().lastOrNull { it.startsWith("ERROR") }?.take(300) ?: text.takeLast(300).ifBlank { e.javaClass.simpleName }
    }

    private fun json(url: String, vararg options: Pair<String, String?>): JSONObject {
        prepare()
        val request = YoutubeDLRequest(url)
        configure(request)
        request.addOption("-J")
        request.addOption("--no-warnings")
        request.addOption("--socket-timeout", "30")
        options.forEach { (k, v) -> if (v == null) request.addOption(k) else request.addOption(k, v) }
        val out = try {
            YoutubeDL.getInstance().execute(request).out
        } catch (e: Exception) {
            throw IOException(message(e))
        }
        val start = out.indexOf('{')
        if (start < 0) throw IOException(t("لم يصل رد من المصدر", "Empty response"))
        return JSONObject(out.substring(start))
    }

    fun info(url: String): LinkInfo {
        val j = json(url, "--no-playlist" to null)
        val formats = j.optJSONArray("formats").objects().map { f ->
            val video = f.str("vcodec") != "none" && f.optInt("height") > 0
            val audio = f.str("acodec") != "none"
            val size = f.optLong("filesize", 0L).takeIf { it > 0 } ?: f.optLong("filesize_approx", 0L)
            FormatInfo(if (video) f.optInt("height") else 0, video, audio, size)
        }
        return LinkInfo(
            j.str("webpage_url").ifEmpty { url }, j.str("title").ifEmpty { Links.fileName(url) },
            j.str("channel").ifEmpty { j.str("uploader") }, j.str("thumbnail"), j.str("description"),
            j.optDouble("duration", 0.0).toLong(), buildOptions(formats)
        )
    }

    private fun image(entry: JSONObject): String {
        val url = entry.optJSONArray("thumbnails").objects().lastOrNull()?.str("url") ?: entry.str("thumbnail")
        return if (url.startsWith("//")) "https:$url" else url
    }

    /** قائمة سريعة (قناة أو قائمة تشغيل أو بحث). limit = 0 تعني الكل. */
    fun list(url: String, limit: Int): Pair<String, List<FeedItem>> {
        val options = mutableListOf<Pair<String, String?>>("--flat-playlist" to null)
        if (limit > 0) options += "--playlist-end" to limit.toString()
        val j = json(url, *options.toTypedArray())
        val owner = j.str("channel").ifEmpty { j.str("uploader") }
        val items = j.optJSONArray("entries").objects().mapNotNull { e ->
            val link = e.str("url").ifEmpty { e.str("webpage_url") }
            if (!link.startsWith("http") || e.str("title") in listOf("[Private video]", "[Deleted video]")) return@mapNotNull null
            val id = Links.videoId(link)
            FeedItem(
                link, e.str("title").ifEmpty { e.str("channel").ifEmpty { link } },
                e.str("channel").ifEmpty { e.str("uploader").ifEmpty { owner } },
                if (id != null) Links.thumb(id) else image(e),
                e.str("upload_date"), e.optDouble("duration", 0.0).toLong()
            )
        }.distinctBy { it.url }
        return j.str("title").removeSuffix(" - Videos") to items
    }

    /** type: video أو channel أو playlist. */
    fun search(query: String, type: String, count: Int): List<FeedItem> {
        if (type == "video") return list("ytsearch$count:$query", count).second
        val filter = if (type == "channel") "EgIQAg%3D%3D" else "EgIQAw%3D%3D"
        val url = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8") + "&sp=" + filter
        return list(url, count).second
    }
}
