package com.osama.downloader

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import androidx.room.Room
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

class StorageException(message: String) : IOException(message)

fun t(ar: String, en: String) = if (Repo.get("lang", "ar") == "ar") ar else en

fun toast(message: String) {
    Handler(Looper.getMainLooper()).post { Toast.makeText(Repo.app, message, Toast.LENGTH_LONG).show() }
}

/** تشغيل عملية في الخلفية مع إظهار أي خطأ للمستخدم وتسجيله. */
fun io(block: suspend CoroutineScope.() -> Unit): Job = Repo.scope.launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Repo.log(e.stackTraceToString().take(1500))
        toast(e.message ?: e.javaClass.simpleName)
    }
}

object Repo {
    lateinit var app: Context
        private set
    lateinit var db: AppDb
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings = MutableStateFlow<Map<String, String>>(emptyMap())
    val library get() = db.library()
    val downloads get() = db.downloads()
    val sources get() = db.sources()

    fun init(context: Context) {
        app = context.applicationContext
        db = Room.databaseBuilder(app, AppDb::class.java, "osama.db").addMigrations(*AppDb.MIGRATIONS).build()
        runBlocking(Dispatchers.IO) { reloadSettings() }
    }

    suspend fun reloadSettings() {
        val values = library.settings().associate { it.name to it.value }
        prefs().edit().putString("lang", values["lang"] ?: "ar").commit()
        settings.value = values
    }

    private fun prefs() = app.getSharedPreferences("boot", Context.MODE_PRIVATE)

    fun get(name: String, default: String) = settings.value[name] ?: default
    fun flag(name: String, default: Boolean) = get(name, if (default) "1" else "0") == "1"

    suspend fun set(name: String, value: String) {
        library.put(SettingsEntity(name, value))
        if (name == "lang") prefs().edit().putString("lang", value).commit()
        settings.value = settings.value + (name to value)
    }

    suspend fun resetSettings() {
        library.clearSettings()
        reloadSettings()
    }

    // ---------- سجل التشخيص ----------
    private val logFile get() = File(app.filesDir, "log.txt")

    @Synchronized
    fun log(message: String) {
        runCatching {
            if (logFile.length() > 100_000) logFile.writeText(logFile.readText().takeLast(40_000))
            logFile.appendText("${Date()}: $message\n")
        }
    }

    fun readLog() = runCatching { logFile.readText().takeLast(20_000) }.getOrDefault("")
    fun clearLog() { logFile.delete() }

    // ---------- مصادر القنوات والقوائم ----------
    private fun FeedItem.entity(source: String, isNew: Boolean) =
        RemoteItemEntity(0, source, url, title, channel, thumbnail, seconds, published, isNew)

    suspend fun addSource(url: String, channel: Boolean) {
        val data = Net.loadSource(url, channel)
        val id = if (channel) sources.add(ChannelEntity(0, data.url, data.name, data.image, data.kind))
        else sources.add(PlaylistEntity(0, data.url, data.name, data.image, data.kind))
        if (id == -1L) throw IOException(t("المصدر مضاف من قبل", "Source already added"))
        sources.addItems(data.items.map { it.entity(data.url, false) })
    }

    /** يعيد عدد الفيديوهات الجديدة. */
    suspend fun refreshSource(url: String, channel: Boolean): Int {
        val data = Net.loadSource(url, channel)
        val existed = sources.itemCount(url) > 0
        return sources.addItems(data.items.map { it.entity(url, existed) }).count { it != -1L }
    }

    suspend fun toggleFavorite(ref: String, list: String, title: String, channel: String, thumbnail: String) {
        if (library.isFavorite(ref, list) > 0) {
            library.removeFavorite(ref, list)
            toast(t("أُزيل من القائمة", "Removed"))
        } else {
            library.addFavorite(FavoriteEntity(ref, list, title, channel, thumbnail))
            toast(if (list == "fav") t("أُضيف للمفضلة", "Added to favorites") else t("أُضيف للمشاهدة لاحقًا", "Added to Watch Later"))
        }
    }
}

/** تنظيم الملفات داخل مجلد المكتبة (الافتراضي أو مجلد يختاره المستخدم عبر SAF). */
object Storage {
    private const val ROOT = "YouTube"
    private val app get() = Repo.app

    /** التنزيلات/YouTube، أو مجلد التطبيق إن رُفض إذن التخزين. */
    @Suppress("DEPRECATION")
    fun defaultRoot(): File {
        val shared = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), ROOT)
        return if ((shared.isDirectory || shared.mkdirs()) && shared.canWrite()) shared
        else File(app.getExternalFilesDir(null) ?: app.filesDir, ROOT)
    }

    fun root(): DocumentFile {
        // مجلد مسترجع من فحص المجلد: هو نفسه جذر المكتبة (مع مجلد فرعي اختياري مثل YouTube)
        val rootTree = Repo.get("rootTree", "")
        if (rootTree.isNotEmpty()) {
            var dir = DocumentFile.fromTreeUri(app, Uri.parse(rootTree))
            if (dir == null || !dir.canWrite()) throw StorageException(
                t("مجلد المكتبة المسترجع غير متاح، استرجعه من جديد من المكتبة أو الإعدادات", "Restored library folder unavailable, restore it again from Library or Settings")
            )
            for (name in Repo.get("rootSub", "").split('/').filter { it.isNotEmpty() }) dir = child(dir!!, name)
            return dir!!
        }
        val tree = Repo.get("tree", "")
        if (tree.isEmpty()) {
            val dir = defaultRoot()
            if (!dir.isDirectory && !dir.mkdirs()) throw StorageException(t("تعذر إنشاء مجلد المكتبة", "Cannot create library folder"))
            return DocumentFile.fromFile(dir)
        }
        val parent = DocumentFile.fromTreeUri(app, Uri.parse(tree))
        if (parent == null || !parent.canWrite()) throw StorageException(
            t("مجلد المكتبة المختار غير متاح، اختره من جديد", "Library folder unavailable, choose it again")
        )
        return child(parent, ROOT)
    }

    private fun child(parent: DocumentFile, name: String): DocumentFile =
        parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name)
            ?: throw StorageException(t("تعذر إنشاء المجلد", "Cannot create folder") + " $name")

    fun dir(parts: List<String>): DocumentFile = parts.fold(root()) { d, p -> child(d, p) }

    fun folderFor(channel: String, playlist: String): List<String> = when {
        !Repo.flag("organize", true) -> listOf("Download")
        else -> listOfNotNull(
            "Download", safeName(channel.ifBlank { "Unknown" }),
            playlist.takeIf { it.isNotBlank() }?.let { safeName(it) }
        )
    }

    fun mime(ext: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.substringAfterLast('.').lowercase()) ?: "application/octet-stream"

    private fun create(dir: DocumentFile, base: String, ext: String): DocumentFile {
        if (dir.uri.scheme == "file") {
            for (n in 1..99) {
                val file = File(dir.uri.path!!, if (n == 1) "$base.$ext" else "$base ($n).$ext")
                if (!file.exists() && runCatching { file.createNewFile() }.getOrDefault(false)) return DocumentFile.fromFile(file)
            }
            throw StorageException(t("تعذر إنشاء الملف", "Cannot create file"))
        }
        var name = "$base.$ext"
        var n = 2
        while (dir.findFile(name) != null) name = "$base (${n++}).$ext"
        val made = dir.createFile(sidecarMime(ext), name) ?: throw StorageException(t("تعذر إنشاء الملف", "Cannot create file"))
        // بعض المزودات تضيف لاحقة حسب النوع (مثل .bin أو .txt) فيفسد اسم الترجمة؛ نعيد الاسم المطلوب
        if (made.name != null && made.name != name) runCatching { made.renameTo(name) }
        return made
    }

    private fun sidecarMime(ext: String) = when (ext.substringAfterLast('.').lowercase()) {
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "json" -> "application/json"
        "txt" -> "text/plain"
        else -> mime(ext)
    }

    /** ملف مرافق (غلاف، وصف، ترجمة) بنفس اسم الفيديو. */
    fun sidecar(folder: List<String>, base: String, ext: String, source: () -> InputStream) {
        val target = create(dir(folder), base, ext)
        write(target, source)
        scanMedia(target.uri)
    }

    private fun scanMedia(uri: Uri) {
        if (uri.scheme == "file") MediaScannerConnection.scanFile(app, arrayOf(uri.path!!), null, null)
    }

    fun baseName(uri: String) = Uri.parse(uri).lastPathSegment.orEmpty().substringAfterLast('/').substringBeforeLast('.')

    fun input(uri: Uri): InputStream = app.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")

    private fun write(target: DocumentFile, source: () -> InputStream) {
        try {
            val out = app.contentResolver.openOutputStream(target.uri) ?: throw StorageException("Cannot write")
            out.use { o -> source().use { it.copyTo(o, 65_536) } }
        } catch (e: IOException) {
            target.delete()
            throw StorageException(t("مشكلة في التخزين: ", "Storage problem: ") + e.message)
        }
    }

    private fun sha(source: () -> InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        source().use { input ->
            val buffer = ByteArray(65_536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** ينسخ الملف للمكتبة ويقرأ بياناته. يعيد null إن كان مكررًا. */
    suspend fun addToLibrary(
        meta: VideoEntity, ext: String, folder: List<String> = folderFor(meta.channel, meta.playlist),
        name: String = meta.title, allowDuplicate: Boolean = false, source: () -> InputStream
    ): VideoEntity? {
        val hash = sha(source)
        if (!allowDuplicate && Repo.flag("dedupe", true)) {
            val old = Repo.library.bySha(hash)
            if (old != null && exists(old.uri)) return null
        }
        val target = create(dir(folder), safeName(name), ext)
        write(target, source)
        scanMedia(target.uri)
        var video = meta.copy(uri = target.uri.toString(), sha = hash, format = ext, sizeBytes = size(target.uri.toString()))
        video = inspect(video)
        // نسخة من الغلاف بجانب الفيديو بنفس اسمه، فتبقى بعد الاسترداد وإعادة التثبيت
        if (Repo.flag("coverSidecar", true) && video.thumbnail.startsWith("/")) runCatching {
            val cover = File(video.thumbnail)
            if (cover.exists()) {
                val image = create(dir(folder), (target.name ?: safeName(name)).substringBeforeLast('.'), cover.extension.ifBlank { "jpg" })
                write(image) { cover.inputStream() }
            }
        }.onFailure { Repo.log("cover sidecar: ${it.message}") }
        // بيانات الفيديو وصورة قناته بجانبه لتُسترجع كاملة بعد إعادة التثبيت
        runCatching {
            Sidecars.writeMeta(video, dir(folder).uri, target.name ?: "")
            Sidecars.avatar(video.channel)
        }.onFailure { Repo.log("meta sidecar: ${it.message}") }
        val id = Repo.library.add(video)
        return video.copy(id = id)
    }

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp")
    private var coversChecked = false

    internal fun coverOk(path: String) = path.startsWith("/") && File(path).exists()

    /**
     * يحفظ صورة كغلاف داخل التطبيق ويعيد مساره. اللقطات من الفيديو تُسمّى frame- لتُستبدل لاحقًا بالغلاف الأصلي،
     * أما الأغلفة الحقيقية فتُحفظ بجودة عالية (حتى 1280 بكسل عرضًا).
     */
    private fun saveThumb(source: Bitmap, frame: Boolean = false): String {
        val name = (if (frame) "frame-" else "") + UUID.randomUUID() + ".jpg"
        val file = File(File(app.filesDir, "thumbs").apply { mkdirs() }, name)
        val limit = if (frame) 960 else 1280
        val w = limit.coerceAtMost(source.width)
        val scaled = if (w == source.width) source else Bitmap.createScaledBitmap(source, w, (source.height * w / source.width).coerceAtLeast(1), true)
        file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return file.absolutePath
    }

    /** مفتاح مجلد الملف: معرّف المستند أو المسار بدون اسم الملف، ليتطابق الفيديو مع صورته مهما اختلف أصل الشجرة. */
    private fun dirKey(uri: String): String {
        val u = Uri.parse(uri)
        val full = if (u.scheme == "file") u.path.orEmpty()
        else runCatching { DocumentsContract.getDocumentId(u) }.getOrDefault(u.lastPathSegment.orEmpty())
        return full.substringBeforeLast('/')
    }

    /** كل الصور في مجلد المكتبة: (مجلد|اسم بدون امتداد) ← رابط الصورة. */
    private fun imageIndex(): Map<String, Uri> {
        val root = root()
        val map = HashMap<String, Uri>()
        if (root.uri.scheme == "file") {
            File(root.uri.path!!).walkTopDown().filter { it.isFile && it.extension.lowercase() in imageExtensions }
                .forEach { map[it.parent.orEmpty() + "|" + it.nameWithoutExtension.lowercase()] = Uri.fromFile(it) }
            return map
        }
        val queue = ArrayDeque<String>()
        queue += DocumentsContract.getDocumentId(root.uri)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 5000) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(root.uri, queue.removeFirst())
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            app.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0).orEmpty()
                    val name = c.getString(1).orEmpty()
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) queue += id
                    else if (name.substringAfterLast('.', "").lowercase() in imageExtensions)
                        map[id.substringBeforeLast('/') + "|" + name.substringBeforeLast('.').lowercase()] =
                            DocumentsContract.buildDocumentUriUsingTree(root.uri, id)
                }
            }
        }
        return map
    }

    /** ينسخ صورة الغلاف الموجودة بجانب الفيديو كما هي (بنفس جودتها الأصلية)، ويصغّرها فقط إن كانت ضخمة جدًا. */
    internal fun importCover(source: Uri): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        input(source).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        val extension = when (bounds.outMimeType) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        val target = File(File(app.filesDir, "thumbs").apply { mkdirs() }, "${UUID.randomUUID()}.$extension")
        if (bounds.outWidth <= 2560) {
            input(source).use { from -> target.outputStream().use { to -> from.copyTo(to, 65_536) } }
            target.absolutePath
        } else {
            val options = BitmapFactory.Options().apply { inSampleSize = (bounds.outWidth / 1920).coerceAtLeast(1) }
            val bitmap = input(source).use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            saveThumb(bitmap)
        }
    }.getOrNull()

    private fun frameCover(uri: String): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(app, Uri.parse(uri))
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") null
            else retriever.getFrameAtTime(1_000_000)?.let { saveThumb(it, frame = true) }
        } catch (e: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    /**
     * يعيد الأغلفة الناقصة (بعد الاسترداد أو إعادة التثبيت): يبحث عن صورة بنفس اسم الفيديو بجانبه،
     * وإن لم يجدها يلتقط لقطة من الفيديو نفسه. يعمل مرة لكل جلسة ما لم يُطلب إجباريًا.
     */
    suspend fun repairCovers(force: Boolean = false): Int = withContext(Dispatchers.IO) {
        if (!force && coversChecked) return@withContext 0
        val missing = Repo.library.all().filter { !coverOk(it.thumbnail) }
        if (missing.isEmpty()) {
            coversChecked = true
            return@withContext 0
        }
        val images = try {
            imageIndex()
        } catch (e: Exception) {
            Repo.log("covers: ${e.message}")
            return@withContext 0
        }
        coversChecked = true
        var fixed = 0
        for (v in missing) {
            val next = images[dirKey(v.uri) + "|" + baseName(v.uri).lowercase()]?.let { importCover(it) } ?: frameCover(v.uri)
            if (next != null) {
                Repo.library.update(v.copy(thumbnail = next))
                fixed++
            }
        }
        fixed
    }

    private val coverTried = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val resChecked = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** عرض صورة الغلاف المحفوظة بالبكسل (0 إن تعذرت قراءتها). */
    private fun coverWidth(path: String): Int = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        bounds.outWidth.coerceAtLeast(0)
    }.getOrDefault(0)

    /** غلاف صغير (من نسخ قديمة صغّرت الصورة إلى 480px) يمكن استبداله بالأصلي من يوتيوب. */
    private fun lowRes(v: VideoEntity): Boolean {
        if (!coverOk(v.thumbnail) || isFrameCover(v.thumbnail)) return false
        if (resChecked.put(v.uri, true) != null) return false
        val width = coverWidth(v.thumbnail)
        return width in 1..639
    }

    /** يكتب الغلاف الجديد بجانب الفيديو بدل القديم الصغير، فيعود بجودته بعد أي استرجاع. */
    private fun refreshSidecarCover(v: VideoEntity, cover: File) {
        if (!Repo.flag("coverSidecar", true)) return
        val uri = Uri.parse(v.uri)
        val parent = Fs.parentOf(uri) ?: return
        val base = baseName(v.uri)
        val names = Fs.children(parent)
        names.filter { !it.dir && it.name.substringBeforeLast('.') == base && it.name.substringAfterLast('.', "").lowercase() in imageExtensions }
            .forEach { Fs.delete(it.uri) }
        Fs.write(parent, "$base.jpg", "image/jpeg") { out -> cover.inputStream().use { it.copyTo(out, 65_536) } }
    }

    /**
     * يجلب من يوتيوب الأغلفة الناقصة، ويستبدل اللقطات الملتقطة من الفيديو بالغلاف الأصلي عالي الجودة،
     * للفيديوهات التي لها رابط أصلي، عند وجود إنترنت. يعيد عدد ما جُلب.
     */
    suspend fun fetchCoversOnline(): Int = withContext(Dispatchers.IO) {
        if (!Net.online(app)) return@withContext 0
        var fixed = 0
        var upgraded = 0
        for (v in Repo.library.all().filter { !coverOk(it.thumbnail) || isFrameCover(it.thumbnail) || lowRes(it) }) {
            val id = Links.videoId(v.originalUrl.substringBefore('#')) ?: continue
            if (coverTried.put(v.uri, true) != null) continue
            val oldWidth = if (coverOk(v.thumbnail) && !isFrameCover(v.thumbnail)) coverWidth(v.thumbnail) else 0
            var bitmap: Bitmap? = null
            var network = false
            for (link in Links.thumbsBest(id)) {
                try {
                    val connection = java.net.URL(link).openConnection()
                    connection.connectTimeout = 8_000
                    connection.readTimeout = 10_000
                    val bytes = connection.getInputStream().use { it.readBytes() }
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    // maxresdefault غير موجودة لكل الفيديوهات وقد تعيد صورة صغيرة جدًا؛ نكمل للتالي
                    if (bitmap != null && bitmap.width >= 320) break
                    bitmap = null
                } catch (e: java.io.FileNotFoundException) {
                    // هذا الحجم غير متوفر: نجرّب الأصغر
                } catch (e: Exception) {
                    network = true
                    Repo.log("cover online: ${e.message}")
                    break
                }
            }
            if (bitmap == null) {
                if (network) coverTried.remove(v.uri)
                continue
            }
            // لا نستبدل غلافًا بآخر أصغر منه
            if (oldWidth > 0 && bitmap.width <= oldWidth) continue
            val old = v.thumbnail
            val saved = saveThumb(bitmap)
            Repo.library.update(v.copy(thumbnail = saved))
            if (isFrameCover(old)) runCatching { File(old).delete() }
            runCatching { refreshSidecarCover(v, File(saved)) }.onFailure { Repo.log("cover sidecar refresh: ${it.message}") }
            if (oldWidth in 1..639) upgraded++
            fixed++
        }
        if (upgraded > 0) Repo.set("coversUpgraded", ((Repo.get("coversUpgraded", "0").toIntOrNull() ?: 0) + upgraded).toString())
        fixed
    }

    internal fun inspect(v: VideoEntity): VideoEntity {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(app, Uri.parse(v.uri))
            fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            var width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            var height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L) width = height.also { height = width }
            var thumbnail = v.thumbnail
            if (width > 0 && !thumbnail.startsWith("/")) retriever.getFrameAtTime(1_000_000)?.let { frame -> thumbnail = saveThumb(frame, frame = true) }
            v.copy(durationMs = number(MediaMetadataRetriever.METADATA_KEY_DURATION), width = width, height = height, thumbnail = thumbnail)
        } catch (e: RuntimeException) {
            Repo.log("metadata: ${e.message}")
            v
        } finally {
            retriever.release()
        }
    }

    fun exists(uri: String): Boolean {
        val u = Uri.parse(uri)
        return if (u.scheme == "file") File(u.path!!).exists()
        else runCatching { DocumentFile.fromSingleUri(app, u)?.exists() == true }.getOrDefault(false)
    }

    fun size(uri: String): Long {
        val u = Uri.parse(uri)
        return if (u.scheme == "file") File(u.path!!).length() else DocumentFile.fromSingleUri(app, u)?.length() ?: 0L
    }

    private fun deleteFile(uri: String): Boolean {
        val u = Uri.parse(uri)
        if (!exists(uri)) return true
        return if (u.scheme == "file") File(u.path!!).delete()
        else DocumentsContract.deleteDocument(app.contentResolver, u)
    }

    suspend fun remove(v: VideoEntity, file: Boolean = true) {
        val parent = if (file) Fs.parentOf(Uri.parse(v.uri)) else null
        val fileName = if (file) Fs.name(Uri.parse(v.uri)) else ""
        if (file && !deleteFile(v.uri)) throw StorageException(t("تعذر حذف الملف", "Could not delete file"))
        if (file) Sidecars.drop(parent, fileName)
        Repo.library.delete(v)
        Repo.library.removeAllFavorites(v.uri)
        Repo.library.removeFromAllLists(v.uri)
        Repo.library.removeHistory(v.uri)
        if (v.thumbnail.startsWith("/")) File(v.thumbnail).delete()
    }

    /** يحل فيديو جديدًا محل قديم: تنتقل المفضلة والقوائم والسجل وعدد التشغيل، ثم يُحذف القديم وملحقاته. */
    suspend fun replaceWith(old: VideoEntity, new: VideoEntity) {
        if (old.uri == new.uri) return
        Repo.library.moveFavorites(old.uri, new.uri)
        Repo.library.moveListItems(old.uri, new.uri)
        Repo.library.moveHistory(old.uri, new.uri)
        if (old.plays > 0) Repo.library.setPlays(new.uri, old.plays)
        remove(old)
    }

    private suspend fun relocate(old: VideoEntity, new: VideoEntity) {
        Repo.library.update(new)
        Repo.library.moveFavorites(old.uri, new.uri)
        Repo.library.moveListItems(old.uri, new.uri)
        Repo.library.moveHistory(old.uri, new.uri)
    }

    suspend fun rename(v: VideoEntity, title: String) {
        val name = "${safeName(title)}.${v.format}"
        val u = Uri.parse(v.uri)
        val parent = Fs.parentOf(u)
        val oldName = Fs.name(u)
        val newUri = if (u.scheme == "file") {
            val old = File(u.path!!)
            val target = File(old.parentFile, name)
            if (target != old && (target.exists() || !old.renameTo(target)))
                throw StorageException(t("الاسم مستخدم أو تعذرت إعادة التسمية", "Name taken or rename failed"))
            Uri.fromFile(target)
        } else {
            DocumentsContract.renameDocument(app.contentResolver, u, name) ?: u
        }
        val renamed = v.copy(title = title.trim(), uri = newUri.toString())
        relocate(v, renamed)
        // الملفات المرافقة تتبع الاسم الجديد وتُحدَّث بياناتها
        runCatching {
            val newName = Fs.name(newUri).ifEmpty { name }
            if (oldName.isNotEmpty() && oldName != newName) Sidecars.rename(parent, oldName, newName)
            if (parent != null) Sidecars.writeMeta(renamed, parent, newName)
        }.onFailure { Repo.log("rename sidecar: ${it.message}") }
    }

    suspend fun move(v: VideoEntity, folder: List<String>, playlist: String = v.playlist) {
        if (!exists(v.uri)) throw StorageException(t("الملف مفقود", "File is missing"))
        val target = create(dir(folder), safeName(v.title), v.format)
        write(target) { input(Uri.parse(v.uri)) }
        scanMedia(target.uri)
        val moved = v.copy(uri = target.uri.toString(), playlist = playlist)
        relocate(v, moved)
        val oldParent = Fs.parentOf(Uri.parse(v.uri))
        val oldName = Fs.name(Uri.parse(v.uri))
        deleteFile(v.uri)
        // الغلاف والبيانات تنتقل مع الفيديو
        runCatching {
            Sidecars.drop(oldParent, oldName)
            Sidecars.ensure(moved, HashMap())
            Sidecars.avatar(moved.channel)
        }.onFailure { Repo.log("move sidecar: ${it.message}") }
    }

    /** ينقل الملفات الموجودة خارج مجلد المكتبة الحالي إليه. */
    suspend fun moveAll(): Int {
        val tree = Repo.get("rootTree", "").ifEmpty { Repo.get("tree", "") }
        val prefix = if (tree.isEmpty()) Uri.fromFile(defaultRoot()).toString() else tree
        var moved = 0
        Repo.library.all().filter { !it.uri.startsWith(prefix) && exists(it.uri) }.forEach {
            move(it, folderFor(it.channel, it.playlist))
            moved++
        }
        return moved
    }

    suspend fun import(uris: List<Uri>) {
        var added = 0
        var skipped = 0
        uris.forEach { uri ->
            val name = DocumentFile.fromSingleUri(app, uri)?.name ?: "video.mp4"
            if (name.endsWith(".zip", ignoreCase = true)) {
                Packages.import(uri)
                return@forEach
            }
            val ext = name.substringAfterLast('.', "mp4")
            val result = addToLibrary(VideoEntity(title = name.substringBeforeLast('.')), ext, listOf("Imported")) { input(uri) }
            if (result == null) skipped++ else added++
        }
        toast(t("استيراد: $added — مكرر: $skipped", "Imported: $added — duplicates: $skipped"))
    }

    /** يستخرج مسار AAC إلى ملف M4A. */
    suspend fun extractAudio(v: VideoEntity) {
        val temp = File(app.cacheDir, "audio-${v.id}.m4a")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(app, Uri.parse(v.uri), null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            } ?: throw IOException(t("لا يوجد صوت AAC قابل للاستخراج", "No extractable AAC audio track"))
            extractor.selectTrack(track)
            val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val out = muxer.addTrack(extractor.getTrackFormat(track))
                muxer.start()
                val buffer = ByteBuffer.allocate(1 shl 20)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, extractor.sampleTime.coerceAtLeast(0), flags)
                    muxer.writeSampleData(out, buffer, info)
                    extractor.advance()
                }
                muxer.stop()
            } finally {
                muxer.release()
            }
            val meta = v.copy(id = 0, title = v.title + " - audio", thumbnail = "", addedAt = System.currentTimeMillis())
            val result = addToLibrary(meta, "m4a") { temp.inputStream() }
            toast(if (result == null) t("الملف الصوتي موجود", "Audio already exists") else t("تم استخراج الصوت", "Audio extracted"))
        } finally {
            extractor.release()
            temp.delete()
        }
    }

    /** نسخة تظهر في معرض الجهاز (أندرويد 10 فأحدث، بلا صلاحيات). */
    fun exportToGallery(v: VideoEntity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val audio = v.width == 0
        val collection = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${safeName(v.title)}.${v.format}")
            put(MediaStore.MediaColumns.MIME_TYPE, mime(v.format))
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/$ROOT")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = app.contentResolver
        val uri = resolver.insert(collection, values) ?: throw StorageException("MediaStore error")
        try {
            resolver.openOutputStream(uri)!!.use { out -> input(Uri.parse(v.uri)).use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            toast(t("تم الحفظ في المعرض", "Saved to gallery"))
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun freeBytes() = StatFs((app.getExternalFilesDir(null) ?: app.filesDir).path).availableBytes
    fun deviceBytes() = StatFs((app.getExternalFilesDir(null) ?: app.filesDir).path).totalBytes

    /** يحذف الملفات الجزئية اليتيمة والكاش، ويعيد الحجم المحرر. */
    suspend fun cleanTemp(): Long {
        var freed = 0L
        File(app.filesDir, "partials").listFiles()?.forEach { f ->
            val download = f.name.substringBefore('.').toLongOrNull()?.let { Repo.downloads.byId(it) }
            if (download == null || download.status == St.COMPLETED) {
                freed += f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                f.deleteRecursively()
            }
        }
        app.cacheDir.listFiles()?.forEach { f ->
            freed += f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            f.deleteRecursively()
        }
        return freed
    }
}

/**
 * نسخ احتياطي للبيانات (بدون ملفات الفيديو نفسها): ملف ZIP فيه data.json وأغلفة الفيديوهات وصور القنوات.
 * الاسترداد يدمج بلا تكرار ويربط المفضلة وسجل المشاهدة بأماكن الفيديوهات الحالية.
 */
object Backup {
    private val tables = listOf("videos", "channels", "playlists", "remote_items", "favorites", "history", "settings")
    private val secrets = listOf("apiKey", "tree", "rootTree", "rootSub", "queuePaused", "lastUpdate")
    val secretKeys: Set<String> get() = secrets.toSet() + setOf("recentSearches", "recentLinks")

    /** إعدادات التطبيق بلا المفاتيح ومسارات الشجرة، لتُحفظ في النسخة الكاملة. */
    fun settingsSnapshot(): String {
        val out = JSONObject()
        Repo.settings.value.forEach { (key, value) -> if (key !in secretKeys) out.put(key, value) }
        return out.toString()
    }

    fun export(version: Int = 1): String {
        val data = JSONObject()
        val db = Repo.db.openHelper.readableDatabase
        (tables + listOf("user_lists", "user_list_items")).forEach { table ->
            val rows = JSONArray()
            db.query("SELECT * FROM $table").use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> row.put(c.getColumnName(i), c.getLong(i))
                        Cursor.FIELD_TYPE_FLOAT -> row.put(c.getColumnName(i), c.getDouble(i))
                        Cursor.FIELD_TYPE_STRING -> row.put(c.getColumnName(i), c.getString(i))
                    }
                    if (table != "settings" || row.optString("name") !in secrets) rows.put(row)
                }
            }
            data.put(table, rows)
        }
        return JSONObject().put("app", "osama-downloader").put("version", version).put("tables", data).toString()
    }

    /** ZIP: data.json (كل الجداول) + covers/<id>.jpg + avatars/<قناة>.jpg. لا يغلق المجرى إلا بإغلاق الـ ZIP. */
    fun exportZip(out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            zip.setLevel(6)
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(export(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.setLevel(0)
            Repo.db.openHelper.readableDatabase.query("SELECT id, thumbnail FROM videos").use { c ->
                while (c.moveToNext()) {
                    val file = c.getString(1)?.takeIf { it.startsWith("/") }?.let { File(it) }?.takeIf { it.exists() } ?: continue
                    zip.putNextEntry(ZipEntry("covers/${c.getLong(0)}.jpg"))
                    file.inputStream().use { it.copyTo(zip, 65_536) }
                    zip.closeEntry()
                }
            }
            File(Repo.app.filesDir, "avatars").listFiles().orEmpty().filter { it.isFile && it.extension == "jpg" }.forEach { file ->
                zip.putNextEntry(ZipEntry("avatars/${file.name}"))
                file.inputStream().use { it.copyTo(zip, 65_536) }
                zip.closeEntry()
            }
        }
    }

    /** يدمج نسخة ZIP (أو ملف JSON قديم) في بيانات التطبيق؛ replace = true يستبدل القوائم والإعدادات لا الفيديوهات. */
    suspend fun restoreAny(input: InputStream, replace: Boolean) {
        val buffered = BufferedInputStream(input, 65_536)
        buffered.mark(4)
        val head = ByteArray(2)
        val n = buffered.read(head)
        buffered.reset()
        if (n == 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) restoreZip(buffered, replace)
        else restore(String(buffered.readBytes(), Charsets.UTF_8), replace)
    }

    suspend fun restoreZip(input: InputStream, replace: Boolean) = withContext(Dispatchers.IO) {
        val temp = File(Repo.app.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        try {
            var text: String? = null
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    when {
                        entry.name == "data.json" -> text = String(zip.readBytes(), Charsets.UTF_8)
                        entry.name.startsWith("covers/") && Regex("[0-9]+\\.jpg").matches(name) ->
                            File(temp, name).outputStream().use { zip.copyTo(it, 65_536) }
                        entry.name.startsWith("avatars/") && name.endsWith(".jpg") -> {
                            val target = Avatars.file(name.removeSuffix(".jpg"))
                            if (!target.exists()) {
                                target.parentFile?.mkdirs()
                                target.outputStream().use { zip.copyTo(it, 65_536) }
                                Avatars.refresh()
                            }
                        }
                    }
                }
            }
            restoreData(text ?: throw IOException(t("ملف النسخة الاحتياطية غير صالح", "Invalid backup file")), replace, temp)
        } finally {
            temp.deleteRecursively()
        }
    }

    /** استعادة من JSON فقط (النسخ القديمة). */
    suspend fun restore(text: String, replace: Boolean) = restoreData(text, replace, null)

    private suspend fun restoreData(text: String, replace: Boolean, covers: File?) {
        val root = runCatching { JSONObject(text) }.getOrNull()
        if (root?.optString("app") != "osama-downloader" || root.optInt("version") !in 1..2)
            throw IOException(t("ملف النسخة الاحتياطية غير صالح", "Invalid backup file"))
        val data = root.getJSONObject("tables")

        // الفيديوهات: لا يُدخل منها إلا ما ملفه موجود فعلًا ولم يكن مكررًا
        val byKey = HashMap<String, VideoEntity>()
        Repo.library.all().forEach {
            byKey[identityKey(it.originalUrl, it.title, it.sizeBytes, it.height)] = it
            byKey[fileKey(Storage.baseName(it.uri), it.sizeBytes)] = it
        }
        val uriMap = HashMap<String, String>()
        val idToUri = HashMap<Long, String>()
        val newVideos = mutableListOf<JSONObject>()
        val videoRows = data.optJSONArray("videos") ?: JSONArray()
        for (i in 0 until videoRows.length()) {
            val row = videoRows.getJSONObject(i)
            val uri = row.optString("uri")
            val size = row.optLong("sizeBytes")
            val hit = byKey[identityKey(row.optString("originalUrl"), row.optString("title"), size, row.optInt("height"))]
                ?: byKey[fileKey(Storage.baseName(uri), size)]
            when {
                hit != null -> { uriMap[uri] = hit.uri; idToUri[row.optLong("id")] = hit.uri }
                uri.isNotEmpty() && Storage.exists(uri) -> { newVideos += row; uriMap[uri] = uri; idToUri[row.optLong("id")] = uri }
            }
        }

        Repo.db.runInTransaction(Runnable {
            val db = Repo.db.openHelper.writableDatabase
            tables.forEach { table ->
                val rows = if (table == "videos") JSONArray(newVideos) else data.optJSONArray(table) ?: return@forEach
                if (replace && table != "videos") {
                    if (table == "settings") db.execSQL("DELETE FROM settings WHERE name NOT IN ('apiKey','tree','rootTree','rootSub')")
                    else db.execSQL("DELETE FROM $table")
                }
                val columns = mutableListOf<String>()
                db.query("PRAGMA table_info($table)").use { c -> while (c.moveToNext()) columns += c.getString(1) }
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    if (table == "settings" && row.optString("name") in secrets) continue
                    // المفضلة وسجل المشاهدة تتبع أماكن الفيديوهات الحالية
                    val refColumn = when (table) { "favorites" -> "ref"; "history" -> "uri"; else -> null }
                    if (refColumn != null) {
                        val ref = row.optString(refColumn)
                        val local = ref.startsWith("file:") || ref.startsWith("content:")
                        if (local && ref !in uriMap) continue
                        uriMap[ref]?.let { row.put(refColumn, it) }
                    }
                    if (table == "videos" && !Storage.coverOk(row.optString("thumbnail"))) row.put("thumbnail", "")
                    val values = ContentValues()
                    columns.filter { it != "id" && row.has(it) }.forEach { column ->
                        when (val value = row.get(column)) {
                            is Int -> values.put(column, value)
                            is Long -> values.put(column, value)
                            is Double -> values.put(column, value)
                            else -> values.put(column, value.toString())
                        }
                    }
                    db.insert(table, SQLiteDatabase.CONFLICT_IGNORE, values)
                }
            }
        })
        Repo.reloadSettings()

        // قوائم المستخدم: تُدمج بالاسم، وعناصرها تتبع أماكن الفيديوهات الحالية
        val listIds = HashMap<Long, Long>()
        val listRows = data.optJSONArray("user_lists") ?: JSONArray()
        for (i in 0 until listRows.length()) {
            val row = listRows.getJSONObject(i)
            val name = row.optString("name").trim().take(80)
            if (name.isEmpty()) continue
            val existing = Repo.library.listsOnce().firstOrNull { it.name == name }
            listIds[row.optLong("id")] = existing?.id ?: UserLists.create(name)
        }
        val itemRows = data.optJSONArray("user_list_items") ?: JSONArray()
        for (i in 0 until itemRows.length()) {
            val row = itemRows.getJSONObject(i)
            val listId = listIds[row.optLong("listId")] ?: continue
            val ref = row.optString("ref")
            val local = ref.startsWith("file:") || ref.startsWith("content:")
            if (local && ref !in uriMap) continue
            Repo.library.addToList(UserListItemEntity(listId, uriMap[ref] ?: ref))
        }

        // أغلفة النسخة للفيديوهات التي لا غلاف لها حاليًا
        if (covers != null) {
            val library = Repo.library.all().associateBy { it.uri }
            for ((oldId, uri) in idToUri) {
                val video = library[uri] ?: continue
                val file = File(covers, "$oldId.jpg").takeIf { it.exists() } ?: continue
                if (Storage.coverOk(video.thumbnail)) continue
                Storage.importCover(Uri.fromFile(file))?.let { Repo.library.update(video.copy(thumbnail = it)) }
            }
        }
        val fixed = runCatching { Storage.repairCovers(force = true) }.getOrDefault(0)
        if (fixed > 0) toast(t("تم استرجاع $fixed غلاف", "Restored $fixed covers"))
    }

    fun autoFile() = File(Repo.app.filesDir, "autobackup.json")

    /** نسخة ZIP داخل مجلد المكتبة نفسه (تبقى بعد إعادة التثبيت). لا تُكتب والمكتبة فارغة كي لا تمحو نسخة جيدة. */
    suspend fun writeFolderZip(force: Boolean = false) {
        if (Repo.library.all().isEmpty()) return
        val root = Storage.root().uri
        val existing = Fs.children(root).firstOrNull { it.name == BACKUP_NAME && !it.dir }
        if (!force && existing != null && System.currentTimeMillis() - existing.modified < 43_200_000L) return
        Fs.write(root, BACKUP_NAME, "application/zip", existing) { exportZip(it) }
    }

    /** لقطة يومية تلقائية للحماية من تلف قاعدة البيانات، ونسخة ZIP في مجلد المكتبة. */
    suspend fun auto() {
        runCatching { writeFolderZip() }.onFailure { Repo.log("folder backup: ${it.message}") }
        val file = autoFile()
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < 86_400_000) return
        val json = export()
        val data = JSONObject(json).getJSONObject("tables")
        if (tables.dropLast(1).all { data.getJSONArray(it).length() == 0 }) return
        val temp = File(file.path + ".tmp")
        temp.writeText(json)
        temp.renameTo(file)
    }
}
