package com.osama.downloader

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * حزمة OSAMA: ملف ZIP يضم الفيديوهات مرتبة بمجلدات القنوات، مع أغلفتها وصور القنوات وملف manifest.json،
 * فيفتحها التطبيق الآخر ويعيد كل شيء إلى قناته. يمكن فتحها على الكمبيوتر أيضًا لأن المسارات مقروءة.
 */
object Packages {
    private const val MANIFEST = "manifest.json"

    private fun dir() = File(Repo.app.cacheDir, "share").apply { mkdirs() }

    fun clean() {
        runCatching { File(Repo.app.cacheDir, "share").deleteRecursively() }
        runCatching { File(Repo.app.cacheDir, "import").deleteRecursively() }
    }

    /** limit = null: ملف واحد (الافتراضي)، وإلا يُقسم بحسب حجم الجزء الذي اختاره المستخدم. */
    fun plan(videos: List<VideoEntity>, limit: Long?): List<List<VideoEntity>> =
        planParts(videos.map { it.sizeBytes }, limit).map { part -> part.map { videos[it] } }

    private fun unique(used: MutableSet<String>, path: String): String {
        var candidate = path
        var n = 2
        val dot = path.lastIndexOf('.')
        while (!used.add(candidate.lowercase())) {
            candidate = if (dot > 0) path.substring(0, dot) + " ($n)" + path.substring(dot) else "$path ($n)"
            n++
        }
        return candidate
    }

    /** يبني جزءًا من الحزمة في ذاكرة التخزين المؤقت ويعيد الملف؛ progress من 0 إلى 1. */
    suspend fun build(videos: List<VideoEntity>, label: String, part: Int, parts: Int, progress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val app = Repo.app
            val need = videos.sumOf { it.sizeBytes } + 64_000_000L
            if (app.cacheDir.usableSpace < need) throw IOException(
                t("المساحة الفارغة لا تكفي، يلزم ", "Not enough free space, need ") + fmtBytes(need)
            )
            clean()
            val name = safeName("OSAMA " + label + if (parts > 1) " $part-$parts" else "") + ".zip"
            val file = File(dir(), name)
            try {
                BufferedOutputStream(FileOutputStream(file), 65_536).use { write(videos, it, progress) }
            } catch (e: Exception) {
                file.delete()
                throw if (e is IOException) e else IOException(e.message ?: e.javaClass.simpleName)
            }
            file
        }

    /** يكتب الحزمة (ZIP) إلى أي مجرى: ملف أو اتصال شبكة مباشر. لا يغلق المجرى. */
    fun write(videos: List<VideoEntity>, out: OutputStream, progress: (Float) -> Unit, full: Boolean = false, includeSettings: Boolean = false) {
            val used = HashSet<String>()
            // النسخة الكاملة تضيف الملفات المرافقة (ترجمة، تعليقات، وصف…) وحالة كل فيديو (مفضلة، قوائم، تشغيل)
            val sides = HashMap<String, List<Pair<String, Fs.Entry>>>()
            val states = HashMap<String, JSONObject>()
            if (full) {
                val favorites = kotlinx.coroutines.runBlocking { Repo.library.favorites("fav").first() }.map { it.ref }.toSet()
                val listNames = kotlinx.coroutines.runBlocking { Repo.library.listsOnce() }.associate { it.id to it.name }
                for (v in videos) {
                    runCatching {
                        val uri = Uri.parse(v.uri)
                        val parent = Fs.parentOf(uri)
                        val fileName = Fs.name(uri)
                        if (parent != null && fileName.isNotEmpty()) {
                            val base = fileName.substringBeforeLast('.')
                            sides[v.uri] = Fs.children(parent).filter {
                                !it.dir && it.name != fileName && it.name.startsWith("$base.") && !it.name.endsWith(META_SUFFIX) &&
                                    it.name.substringAfterLast('.').lowercase() !in setOf("jpg", "jpeg", "png", "webp")
                            }.map { it.name.removePrefix("$base.") to it }
                        }
                    }.onFailure { Repo.log("backup sidecars: ${it.message}") }
                    val state = JSONObject().put("favorite", v.uri in favorites).put("plays", v.plays)
                    val memberOf = kotlinx.coroutines.runBlocking { Repo.library.listsOf(v.uri) }
                    state.put("lists", JSONArray(memberOf.mapNotNull { listNames[it] }))
                    kotlinx.coroutines.runBlocking { Repo.library.history(v.uri) }?.let {
                        state.put("position", it.positionMs).put("duration", it.durationMs).put("watchedAt", it.watchedAt)
                    }
                    states[v.uri] = state
                }
            }
            val items = JSONArray()
            val plan = videos.map { v ->
                val folder = listOf(safeName(v.channel.ifBlank { "Unknown" })) + listOfNotNull(v.playlist.takeIf { it.isNotBlank() }?.let { safeName(it) })
                val path = unique(used, folder.joinToString("/") + "/" + safeName(v.title) + "." + v.format.ifBlank { "mp4" })
                val cover = v.thumbnail.takeIf { it.startsWith("/") }?.let { File(it) }?.takeIf { it.exists() }
                val coverPath = cover?.let { unique(used, path.substringBeforeLast('.') + "." + it.extension.ifBlank { "jpg" }) }
                Triple(v, path, cover to coverPath)
            }
            // كل بيانات الفيديو (الوصف، الدقة، المدة، تاريخ الإضافة، الفصول…) تسافر معه
            var sideCounter = 0
            val sidePlan = HashMap<String, List<Triple<String, String, Fs.Entry>>>()
            for ((v, path, cover) in plan) {
                val item = Meta.json(v).put("path", path).put("cover", cover.second ?: JSONObject.NULL)
                if (full) {
                    val listed = sides[v.uri].orEmpty().map { (suffix, entry) -> Triple(suffix, "sidecars/${sideCounter++}/${safeName(suffix)}", entry) }
                    sidePlan[v.uri] = listed
                    item.put("sidecars", JSONArray(listed.map { JSONObject().put("suffix", it.first).put("path", it.second) }))
                    states[v.uri]?.let { item.put("state", it) }
                }
                items.put(item)
            }
            val avatars = JSONArray()
            val avatarFiles = videos.map { it.channel }.filter { it.isNotBlank() }.distinct().mapNotNull { channel ->
                Avatars.file(channel).takeIf { it.exists() }?.let { channel to it }
            }
            avatarFiles.forEachIndexed { i, (channel, _) -> avatars.put(JSONObject().put("channel", channel).put("path", "avatars/$i.jpg")) }
            val manifest = JSONObject().put("app", "osama-downloader").put("kind", if (full) "full" else "package").put("version", 1)
                .put("items", items).put("avatars", avatars)
            if (full && includeSettings) manifest.put("settings", JSONObject(Backup.settingsSnapshot()))
            val total = videos.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var done = 0L
            try {
                ZipOutputStream(KeepOpen(out)).use { zip ->
                    // المانيفست أولًا ليقرأه المستورد أثناء القراءة المتتابعة
                    zip.setLevel(6)
                    zip.putNextEntry(ZipEntry(MANIFEST))
                    zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    // الوسائط مضغوطة بلا ضغط (مضغوطة أصلًا) فلا يضيع وقت
                    zip.setLevel(0)
                    avatarFiles.forEachIndexed { i, (_, avatar) ->
                        zip.putNextEntry(ZipEntry("avatars/$i.jpg"))
                        avatar.inputStream().use { it.copyTo(zip, 65_536) }
                        zip.closeEntry()
                    }
                    for ((v, path, cover) in plan) {
                        val image = cover.first
                        val imagePath = cover.second
                        if (image != null && imagePath != null) {
                            zip.putNextEntry(ZipEntry(imagePath))
                            image.inputStream().use { it.copyTo(zip, 65_536) }
                            zip.closeEntry()
                        }
                        for ((_, sidePath, entry) in sidePlan[v.uri].orEmpty()) {
                            runCatching {
                                zip.putNextEntry(ZipEntry(sidePath))
                                Storage.input(entry.uri).use { it.copyTo(zip, 65_536) }
                                zip.closeEntry()
                            }.onFailure { Repo.log("backup side ${entry.name}: ${it.message}") }
                        }
                        zip.putNextEntry(ZipEntry(path))
                        Storage.input(Uri.parse(v.uri)).use { source ->
                            val buffer = ByteArray(65_536)
                            while (true) {
                                val n = source.read(buffer)
                                if (n < 0) break
                                zip.write(buffer, 0, n)
                                done += n
                                progress((done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                        zip.closeEntry()
                    }
                }
            } catch (e: Exception) {
                throw if (e is IOException) e else IOException(e.message ?: e.javaClass.simpleName)
            }
    }

    /** يفتح قائمة مشاركة النظام (بلوتوث، Quick Share، Wi-Fi Direct، واتساب…) لملف الحزمة. */
    fun shareFile(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
        intent.clipData = ClipData.newRawUri("", uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, t("مشاركة الحزمة", "Share package")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** يستورد حزمة OSAMA من ملف ويعيد كل فيديو إلى مجلد قناته مع غلافه؛ true إن نجح. */
    suspend fun import(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val stream = try {
            Storage.input(uri)
        } catch (e: Exception) {
            Repo.log("package open: ${e.message}")
            toast(t("تعذر فتح الحزمة: ", "Could not open the package: ") + (e.message ?: e.javaClass.simpleName))
            return@withContext false
        }
        stream.use { importStream(BufferedInputStream(it, 65_536)) }
    }

    /**
     * نسخة كاملة داخل مجلد يختاره المستخدم: ملف بيانات (القنوات والقوائم والسجل والإعدادات) + أجزاء فيها الفيديوهات
     * بمرافقاتها وأغلفتها وصور القنوات والمفضلة والقوائم. يعيد (الأجزاء الناجحة، الفاشلة).
     */
    suspend fun writeFull(tree: Uri, limit: Long?, progress: (String, Float) -> Unit): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val parent = Fs.docUri(tree)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val videos = Repo.library.all()
        val parts = if (videos.isEmpty()) listOf(emptyList()) else plan(videos, limit)
        var ok = 0
        var failed = 0
        // ملف البيانات الأساسي
        try {
            progress(t("البيانات", "Data"), 0f)
            Fs.write(parent, "OSAMA-Full-$stamp-data.zip", "application/zip") { out -> Backup.exportZip(out) }
            ok++
        } catch (e: Exception) {
            Repo.log("full backup data: ${e.message}")
            failed++
        }
        parts.forEachIndexed { index, part ->
            val name = "OSAMA-Full-$stamp-part-${index + 1}-of-${parts.size}.zip"
            try {
                progress(t("الجزء ${index + 1} من ${parts.size}", "Part ${index + 1} of ${parts.size}"), 0f)
                Fs.write(parent, name, "application/zip") { out ->
                    val buffered = BufferedOutputStream(out, 65_536)
                    write(part, buffered, { progress(t("الجزء ${index + 1} من ${parts.size}", "Part ${index + 1} of ${parts.size}"), it) }, full = true, includeSettings = index == 0)
                    buffered.flush()
                }
                ok++
            } catch (e: Exception) {
                Repo.log("full backup part ${index + 1}: ${e.message}")
                failed++
                runCatching { Fs.children(parent).firstOrNull { it.name == name }?.let { Fs.delete(it.uri) } }
            }
        }
        ok to failed
    }

    /** يحذف ملف الحزمة بعد استيرادها إن سمح النظام؛ false إن تعذر. */
    fun deleteSource(uri: Uri): Boolean {
        val app = Repo.app
        return try {
            when (uri.scheme) {
                "file" -> uri.path?.let { File(it).delete() } ?: false
                "content" ->
                    if (DocumentsContract.isDocumentUri(app, uri)) DocumentsContract.deleteDocument(app.contentResolver, uri)
                    else app.contentResolver.delete(uri, null, null) > 0
                else -> false
            }
        } catch (e: Exception) {
            Repo.log("package delete: ${e.message}")
            false
        }
    }

    /** يستورد حزمة من أي مجرى (ملف أو اتصال مباشر من جهاز آخر)؛ لا يغلق المجرى. */
    suspend fun importStream(input: InputStream): Boolean = withContext(Dispatchers.IO) {
        val app = Repo.app
        val temp = File(app.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        var added = 0
        var skipped = 0
        try {
            var items = emptyMap<String, JSONObject>()
            var coverPaths = emptySet<String>()
            var avatarPaths = emptyMap<String, String>()
            var seenManifest = false
            var sidePaths = emptySet<String>()
            var packedSettings: JSONObject? = null
            val covers = HashMap<String, File>()
            val sideFiles = HashMap<String, File>()
            ZipInputStream(KeepOpenIn(input)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (name == MANIFEST) {
                        val root = runCatching { JSONObject(String(zip.readBytes(), Charsets.UTF_8)) }.getOrNull()
                        if (root?.optString("app") != "osama-downloader" || root.optInt("version") != 1)
                            throw IOException(t("هذه ليست حزمة OSAMA", "This is not an OSAMA package"))
                        val list = root.optJSONArray("items") ?: JSONArray()
                        items = (0 until list.length()).associate { list.getJSONObject(it).getString("path") to list.getJSONObject(it) }
                        coverPaths = items.values.mapNotNull { it.optString("cover").takeIf { c -> c.isNotEmpty() && c != "null" } }.toSet()
                        val avatarList = root.optJSONArray("avatars") ?: JSONArray()
                        avatarPaths = (0 until avatarList.length()).associate {
                            avatarList.getJSONObject(it).getString("path") to avatarList.getJSONObject(it).getString("channel")
                        }
                        sidePaths = items.values.flatMap { item ->
                            val array = item.optJSONArray("sidecars") ?: JSONArray()
                            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("path")?.takeIf { p -> p.isNotEmpty() } }
                        }.toSet()
                        packedSettings = root.optJSONObject("settings")
                        seenManifest = true
                        continue
                    }
                    if (!seenManifest) throw IOException(t("هذه ليست حزمة OSAMA", "This is not an OSAMA package"))
                    val channel = avatarPaths[name]
                    if (channel != null) {
                        val target = Avatars.file(channel)
                        if (!target.exists()) {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it, 65_536) }
                            Avatars.refresh()
                        }
                        continue
                    }
                    if (name in sidePaths) {
                        val side = File(temp, "side-${sideFiles.size}")
                        side.outputStream().use { zip.copyTo(it, 65_536) }
                        sideFiles[name] = side
                        continue
                    }
                    if (name in coverPaths) {
                        val image = File(temp, "cover-${covers.size}")
                        image.outputStream().use { zip.copyTo(it, 65_536) }
                        covers[name] = image
                        continue
                    }
                    val item = items[name] ?: continue
                    val media = File(temp, "media-${UUID.randomUUID()}")
                    try {
                        media.outputStream().use { zip.copyTo(it, 65_536) }
                        val cover = covers.remove(item.optString("cover"))
                        val thumbnail = cover?.let { image ->
                            val target = File(File(app.filesDir, "thumbs").apply { mkdirs() }, "${UUID.randomUUID()}.${name.substringAfterLast('.', "jpg")}")
                            image.copyTo(target, overwrite = true)
                            target.absolutePath
                        }.orEmpty()
                        val meta = Meta.apply(
                            item, VideoEntity(title = name.substringAfterLast('/').substringBeforeLast('.'), thumbnail = thumbnail)
                        ).copy(thumbnail = thumbnail)
                        val ext = item.optString("format").ifBlank { name.substringAfterLast('.', "mp4") }
                        val saved = Storage.addToLibrary(meta, ext) { media.inputStream() }
                        if (saved == null) skipped++ else {
                            added++
                            restoreExtras(saved, item, sideFiles)
                        }
                        cover?.delete()
                    } finally {
                        media.delete()
                    }
                }
            }
            if (!seenManifest) throw IOException(t("هذه ليست حزمة OSAMA", "This is not an OSAMA package"))
            // إعدادات النسخة الكاملة: لا تغيّر ما ضبطه المستخدم هنا، وتملأ فقط ما لم يُضبط بعد
            packedSettings?.let { saved ->
                for (key in saved.keys()) {
                    if (key in Backup.secretKeys || Repo.settings.value.containsKey(key)) continue
                    Repo.set(key, saved.optString(key))
                }
            }
        } catch (e: Exception) {
            Repo.log("package import: ${e.message}")
            toast(t("تعذر استيراد الحزمة: ", "Package import failed: ") + explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar"))
            return@withContext false
        } finally {
            temp.deleteRecursively()
        }
        toast(t("استيراد الحزمة: $added — مكرر: $skipped", "Package imported: $added — duplicates: $skipped"))
        true
    }
}

/** بعد إضافة الفيديو: ترجمته وتعليقاته ووصفه المحفوظة، ثم المفضلة والقوائم وعدد التشغيل وموضع المشاهدة. */
private suspend fun restoreExtras(video: VideoEntity, item: JSONObject, sideFiles: MutableMap<String, File>) {
    val base = Storage.baseName(video.uri)
    val folder = Storage.folderFor(video.channel, video.playlist)
    val sides = item.optJSONArray("sidecars") ?: JSONArray()
    for (i in 0 until sides.length()) {
        val side = sides.optJSONObject(i) ?: continue
        val file = sideFiles.remove(side.optString("path")) ?: continue
        val suffix = side.optString("suffix")
        // اللاحقة تأتي من ملف خارجي: نقبل حروفًا وأرقامًا ونقاطًا وشرطات فقط
        if (suffix.isEmpty() || !Regex("[\\p{L}\\p{N}._ -]+").matches(suffix) || suffix.contains("..")) { file.delete(); continue }
        runCatching { Storage.sidecar(folder, base, suffix) { file.inputStream() } }.onFailure { Repo.log("restore side $suffix: ${it.message}") }
        file.delete()
    }
    val state = item.optJSONObject("state") ?: return
    if (state.optBoolean("favorite")) Repo.library.addFavorite(FavoriteEntity(video.uri, "fav", video.title, video.channel, video.thumbnail))
    val names = state.optJSONArray("lists") ?: JSONArray()
    for (i in 0 until names.length()) {
        val name = names.optString(i).trim().take(80)
        if (name.isEmpty()) continue
        val id = Repo.library.listsOnce().firstOrNull { it.name == name }?.id ?: UserLists.create(name)
        Repo.library.addToList(UserListItemEntity(id, video.uri))
    }
    if (state.optLong("plays") > 0) Repo.library.setPlays(video.uri, state.optLong("plays"))
    if (state.has("position")) Repo.library.saveHistory(
        WatchHistoryEntity(video.uri, state.optLong("position"), state.optLong("duration"), state.optLong("watchedAt"))
    )
}

/** مجرى كتابة لا يُغلق عند إغلاق ZipOutputStream، فيبقى الاتصال مفتوحًا لانتظار رد المستقبِل. */
private class KeepOpen(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
    }

    override fun close() {
        flush()
    }
}

private class KeepOpenIn(input: InputStream) : FilterInputStream(input) {
    override fun close() {}
}

/** اختيار طريقة المشاركة: الملفات كما هي، أو حزمة مرتبة لتطبيق OSAMA. */
@Composable
fun ShareDialog(videos: List<VideoEntity>, label: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var building by remember { mutableStateOf(false) }
    var direct by remember { mutableStateOf(false) }
    if (videos.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    if (building) {
        PackageDialog(videos, label, onClose)
        return
    }
    if (direct) {
        SendDirectDialog(videos, onClose)
        return
    }
    val options = mutableListOf<Pair<String, String>>()
    if (videos.size <= 50) options += "files" to t("الملفات كما هي (واتساب وغيره)", "Plain files (WhatsApp, etc.)")
    options += "direct" to t("إرسال مباشر لجهاز قريب (بدون ملف ZIP)", "Send directly to a nearby device (no ZIP file)")
    options += "package" to t("حزمة مرتبة لتطبيق OSAMA (القناة والغلاف)", "Organized OSAMA package (channel + cover)")
    ChoiceDialog(t("مشاركة", "Share") + " (${videos.size})", options, "", onClose, closeOnPick = false) { key ->
        when (key) {
            "files" -> {
                Tools.share(context, videos)
                onClose()
            }
            "direct" -> direct = true
            else -> building = true
        }
    }
}

@Composable
private fun PackageDialog(videos: List<VideoEntity>, label: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // التقسيم اختيار المستخدم: ملف واحد افتراضيًا، أو أجزاء بحجم يحدده
    var splitKey by remember { mutableStateOf("single") }
    val limit: Long? = when (splitKey) { "500" -> 500_000_000L; "1000" -> 1_000_000_000L; "2000" -> 2_000_000_000L; else -> null }
    val parts = remember(videos, limit) { Packages.plan(videos, limit) }
    val tooBig = parts.any { p -> p.sumOf { it.sizeBytes } > ZIP_SINGLE_LIMIT }
    var part by remember(limit) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(t("مشاركة حزمة مرتبة", "Share organized package")) },
        text = {
            Column {
                Text("${videos.size} " + t("ملف • ", "files • ") + fmtBytes(videos.sumOf { it.sizeBytes }))
                Chips(
                    listOf(
                        "single" to t("ملف واحد", "Single file"), "500" to t("أجزاء 500MB", "500MB parts"),
                        "1000" to t("أجزاء 1GB", "1GB parts"), "2000" to t("أجزاء 2GB", "2GB parts")
                    ),
                    splitKey
                ) { if (!busy) splitKey = it }
                if (tooBig) Text(
                    t(
                        "الحجم أكبر من أن يُحفظ في ملف ZIP واحد (حد 3.9GB). اختر تقسيمًا إلى أجزاء، أو شارك الملف الكبير كملف عادي.",
                        "Too large for a single ZIP (3.9GB limit). Choose parts, or share the large file as a plain file."
                    ),
                    Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                )
                if (parts.size > 1) Text(
                    t(
                        "تُقسم إلى ${parts.size} أجزاء. بعد إرسال كل جزء ارجع هنا للجزء التالي، وانتظر اكتمال الإرسال أولًا.",
                        "Split into ${parts.size} parts. After sending each part, come back for the next, once sending finishes."
                    ),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall
                )
                Text(
                    t(
                        "من قائمة المشاركة اختر Bluetooth أو Quick Share أو Wi-Fi Direct. المستلم يفتح الملف بتطبيق OSAMA فيعيد الفيديوهات لقنواتها بأغلفتها.",
                        "In the share sheet pick Bluetooth, Quick Share or Wi-Fi Direct. The receiver opens the file with OSAMA to restore videos into their channels with covers."
                    ),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall
                )
                if (busy) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 12.dp))
                if (error.isNotEmpty()) Text(error, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && (done || !tooBig),
                onClick = {
                    if (done) onClose()
                    else {
                        busy = true
                        error = ""
                        progress = 0f
                        scope.launch {
                            try {
                                val file = Packages.build(parts[part], label, part + 1, parts.size) { progress = it }
                                Packages.shareFile(context, file)
                                if (part + 1 < parts.size) part++ else done = true
                            } catch (e: Exception) {
                                Repo.log("package build: ${e.message}")
                                error = explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar")
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            ) {
                Text(
                    when {
                        done -> t("تم", "Done")
                        parts.size > 1 -> t("إنشاء ومشاركة الجزء ${part + 1} من ${parts.size}", "Create and share part ${part + 1} of ${parts.size}")
                        else -> t("إنشاء ومشاركة", "Create and share")
                    }
                )
            }
        },
        dismissButton = { TextButton(onClose, enabled = !busy) { Text(t("إغلاق", "Close")) } }
    )
}
