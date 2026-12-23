package com.osama.downloader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * عمليات الملفات على المسارات المباشرة (file) وعلى مجلدات SAF (content) بنفس الواجهة،
 * وبسؤال واحد لكل مجلد بدل سؤال لكل ملف فيبقى المسح سريعًا.
 */
object Fs {
    class Entry(val name: String, val uri: Uri, val dir: Boolean, val size: Long, val modified: Long)

    private val resolver get() = Repo.app.contentResolver

    /** رابط مستند للمجلد؛ يقبل رابط شجرة (tree) أو رابط مستند. */
    fun docUri(uri: Uri): Uri =
        if (uri.scheme == "file" || uri.pathSegments.contains("document")) uri
        else DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))

    fun children(parent: Uri): List<Entry> {
        if (parent.scheme == "file") {
            return File(parent.path.orEmpty()).listFiles().orEmpty().map {
                Entry(it.name, Uri.fromFile(it), it.isDirectory, if (it.isFile) it.length() else 0L, it.lastModified())
            }
        }
        val list = ArrayList<Entry>()
        val doc = docUri(parent)
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(doc, DocumentsContract.getDocumentId(doc))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        resolver.query(query, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0).orEmpty()
                list += Entry(
                    c.getString(1).orEmpty(), DocumentsContract.buildDocumentUriUsingTree(doc, id),
                    c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4)
                )
            }
        }
        return list
    }

    fun name(uri: Uri): String = try {
        if (uri.scheme == "file") File(uri.path.orEmpty()).name
        else androidx.documentfile.provider.DocumentFile.fromSingleUri(Repo.app, uri)?.name.orEmpty()
    } catch (e: Exception) {
        ""
    }

    /** مجلد الملف، أو null إن لم يمكن معرفته (يُتخطى حفظ الملفات المرافقة بهدوء). */
    fun parentOf(uri: Uri): Uri? = try {
        if (uri.scheme == "file") uri.path?.let { File(it).parentFile }?.let { Uri.fromFile(it) }
        else if (Build.VERSION.SDK_INT >= 26) {
            val path = DocumentsContract.findDocumentPath(resolver, uri)?.path
            if (path == null || path.size < 2) null else DocumentsContract.buildDocumentUriUsingTree(uri, path[path.size - 2])
        } else null
    } catch (e: Exception) {
        null
    }

    /** يكتب ملفًا (ويستبدل القديم بنفس الاسم) ويعيد رابطه. */
    fun write(parent: Uri, name: String, mime: String, existing: Entry? = null, body: (OutputStream) -> Unit): Uri {
        if (parent.scheme == "file") {
            val file = File(parent.path.orEmpty(), name)
            file.outputStream().use(body)
            return Uri.fromFile(file)
        }
        val old = existing ?: children(parent).firstOrNull { it.name == name && !it.dir }
        val target = old?.uri ?: DocumentsContract.createDocument(resolver, docUri(parent), mime, name)
            ?: throw IOException("Cannot create $name")
        (resolver.openOutputStream(target, "wt") ?: throw IOException("Cannot write $name")).use(body)
        return target
    }

    fun delete(uri: Uri): Boolean = try {
        if (uri.scheme == "file") File(uri.path.orEmpty()).delete() else DocumentsContract.deleteDocument(resolver, uri)
    } catch (e: Exception) {
        false
    }

    fun rename(uri: Uri, newName: String): Boolean = try {
        if (uri.scheme == "file") {
            val file = File(uri.path.orEmpty())
            val target = File(file.parentFile, newName)
            !target.exists() && file.renameTo(target)
        } else DocumentsContract.renameDocument(resolver, uri, newName) != null
    } catch (e: Exception) {
        false
    }
}

/** بيانات الفيديو في ملف JSON مرافق، فتبقى سليمة بعد حذف التطبيق وتثبيته من جديد. */
object Meta {
    fun json(v: VideoEntity): JSONObject {
        val chapters = JSONArray()
        parseChapters(v.description, v.durationMs).forEach { chapters.put(JSONObject().put("startMs", it.startMs).put("title", it.title)) }
        return JSONObject().put("app", "osama-downloader").put("kind", "video").put("version", 1)
            .put("title", v.title).put("channel", v.channel).put("playlist", v.playlist).put("description", v.description)
            .put("originalUrl", v.originalUrl).put("durationMs", v.durationMs).put("width", v.width).put("height", v.height)
            .put("format", v.format).put("sizeBytes", v.sizeBytes).put("addedAt", v.addedAt).put("sha", v.sha)
            .put("short", isShort(v.width, v.height, v.durationMs)).put("chapters", chapters)
            .put("publishedAt", v.publishedAt).put("views", v.views).put("likes", v.likes).put("commentCount", v.commentCount)
    }

    fun parse(text: String): JSONObject? =
        runCatching { JSONObject(text).takeIf { it.optString("app") == "osama-downloader" } }.getOrNull()

    /** يطبّق بيانات الملف المرافق على كيان أساسي (الرابط والحجم يبقيان من الملف الحقيقي). */
    fun apply(j: JSONObject, base: VideoEntity): VideoEntity = base.copy(
        title = j.optString("title").ifBlank { base.title },
        channel = j.optString("channel", base.channel), playlist = j.optString("playlist", base.playlist),
        description = j.optString("description"), originalUrl = j.optString("originalUrl"),
        durationMs = j.optLong("durationMs", base.durationMs), width = j.optInt("width", base.width),
        height = j.optInt("height", base.height), format = j.optString("format").ifBlank { base.format },
        addedAt = j.optLong("addedAt", base.addedAt).takeIf { it > 0 } ?: base.addedAt, sha = j.optString("sha"),
        publishedAt = j.optLong("publishedAt", 0L), views = j.optLong("views", 0L), likes = j.optLong("likes", 0L),
        commentCount = j.optLong("commentCount", 0L)
    )

    /** يكمّل سجلًا ناقصًا ببيانات الملف المرافق دون تغيير رابطه أو غلافه. */
    fun fill(current: VideoEntity, from: VideoEntity): VideoEntity = current.copy(
        title = from.title, channel = from.channel, playlist = from.playlist, description = from.description,
        originalUrl = from.originalUrl, durationMs = from.durationMs.takeIf { it > 0 } ?: current.durationMs,
        width = from.width.takeIf { it > 0 } ?: current.width, height = from.height.takeIf { it > 0 } ?: current.height,
        format = from.format.ifBlank { current.format }, addedAt = from.addedAt,
        publishedAt = from.publishedAt.takeIf { it > 0 } ?: current.publishedAt, views = from.views.takeIf { it > 0 } ?: current.views,
        likes = from.likes.takeIf { it > 0 } ?: current.likes, commentCount = from.commentCount.takeIf { it > 0 } ?: current.commentCount
    )
}

/** كتابة الملفات المرافقة بجانب الفيديو: بياناته، غلافه، وصورة قناته. */
object Sidecars {
    private val coverExtensions = listOf("jpg", "jpeg", "png", "webp")

    fun writeMeta(video: VideoEntity, parent: Uri, fileName: String) {
        val bytes = Meta.json(video).toString().toByteArray(Charsets.UTF_8)
        Fs.write(parent, fileName + META_SUFFIX, "application/json") { it.write(bytes) }
    }

    /** بيانات الفيديو وغلافه (إن لم يكن له غلاف بجانبه) بجانب ملفه الحالي. */
    fun ensure(video: VideoEntity, listing: MutableMap<Uri, Map<String, Fs.Entry>>): Boolean {
        val uri = Uri.parse(video.uri)
        val parent = Fs.parentOf(uri) ?: return false
        val fileName = Fs.name(uri).ifEmpty { return false }
        val names = listing.getOrPut(parent) { Fs.children(parent).associateBy { it.name } }
        writeMeta(video, parent, fileName)
        val base = baseOf(fileName)
        val hasCover = coverExtensions.any { names.containsKey("$base.$it") }
        val local = video.thumbnail.takeIf { it.startsWith("/") }?.let { File(it) }?.takeIf { it.exists() }
        if (!hasCover && local != null && Repo.flag("coverSidecar", true)) {
            Fs.write(parent, "$base.${local.extension.ifBlank { "jpg" }}", "image/jpeg") { out -> local.inputStream().use { it.copyTo(out, 65_536) } }
        }
        return true
    }

    /** يحذف الملفات المرافقة (البيانات والغلاف) بعد حذف الفيديو. */
    fun drop(parent: Uri?, fileName: String) {
        if (parent == null || fileName.isEmpty()) return
        val base = baseOf(fileName)
        val wanted = setOf(fileName + META_SUFFIX) + coverExtensions.map { "$base.$it" }
        runCatching { Fs.children(parent).filter { it.name in wanted }.forEach { Fs.delete(it.uri) } }
    }

    /** يعيد تسمية الملفات المرافقة مع الفيديو. */
    fun rename(parent: Uri?, oldName: String, newName: String) {
        if (parent == null || oldName.isEmpty()) return
        val oldBase = baseOf(oldName)
        val newBase = baseOf(newName)
        runCatching {
            Fs.children(parent).forEach { entry ->
                when {
                    entry.name == oldName + META_SUFFIX -> Fs.rename(entry.uri, newName + META_SUFFIX)
                    entry.name.substringBeforeLast('.') == oldBase && extensionOf(entry.name) in coverExtensions ->
                        Fs.rename(entry.uri, newBase + "." + extensionOf(entry.name))
                }
            }
        }
    }

    /** صورة القناة داخل مجلدها، فتعود مع المجلد بعد إعادة التثبيت. */
    fun avatar(channel: String) {
        if (channel.isBlank() || !Repo.flag("organize", true)) return
        val image = Avatars.file(channel).takeIf { it.exists() } ?: return
        runCatching {
            val parent = Storage.dir(Storage.folderFor(channel, "")).uri
            if (Fs.children(parent).none { it.name == AVATAR_NAME }) {
                Fs.write(parent, AVATAR_NAME, "image/jpeg") { out -> image.inputStream().use { it.copyTo(out, 65_536) } }
            }
        }.onFailure { Repo.log("avatar sidecar: ${it.message}") }
    }
}

/** حالة عملية الاسترجاع أو المزامنة ليعرضها حوار واحد في أي شاشة. */
object RestoreState {
    var visible by mutableStateOf(false)
    var running by mutableStateOf(false)
    var title by mutableStateOf("")
    var message by mutableStateOf("")
    var summary by mutableStateOf("")
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    @Volatile var cancel = false

    fun begin(name: String, show: Boolean = true) {
        title = name
        message = ""
        summary = ""
        done = 0
        total = 0
        cancel = false
        running = true
        visible = show
    }

    fun progress(index: Int, count: Int, text: String) {
        done = index
        total = count
        message = text
    }

    fun finish(text: String) {
        summary = text
        message = ""
        running = false
    }
}

object Restore {
    class Outcome(val added: Int, val updated: Int, val skipped: Int, val avatars: Int, val failed: Int, val backup: Boolean)

    private const val MAX_FILES = 100_000

    private fun readJson(uri: Uri): JSONObject? =
        runCatching { Meta.parse(String(Storage.input(uri).use { it.readBytes() }, Charsets.UTF_8)) }.getOrNull()

    /** يمشي على المجلد كله (بلا المجلدات المخفية) ويعيد ملفاته بمسارات نسبية. */
    private fun walk(root: Uri, onFile: (LibFile, Uri) -> Unit) {
        val queue = ArrayDeque<Pair<Uri, List<String>>>()
        queue += Fs.docUri(root) to emptyList<String>()
        var count = 0
        while (queue.isNotEmpty() && count < MAX_FILES) {
            val (dir, path) = queue.removeFirst()
            for (entry in Fs.children(dir)) {
                if (RestoreState.cancel) return
                if (entry.dir) {
                    if (!entry.name.startsWith(".") && path.size < 12) queue += entry.uri to (path + entry.name)
                } else {
                    onFile(LibFile(path + entry.name, entry.size, entry.modified), entry.uri)
                    if (++count % 50 == 0) RestoreState.message = t("جارٍ فحص المجلد… $count ملف", "Scanning folder… $count files")
                }
            }
        }
    }

    private suspend fun scan(scanRoot: Uri, inPlace: Boolean): Outcome {
        val files = ArrayList<LibFile>()
        val uris = HashMap<LibFile, Uri>()
        walk(scanRoot) { f, u -> files += f; uris[f] = u }
        val groups = groupLibrary(files)

        val existing = Repo.library.all()
        val byUri = existing.associateBy { it.uri }
        val byKey = HashMap<String, VideoEntity>()
        fun track(e: VideoEntity) {
            byKey[identityKey(e.originalUrl, e.title, e.sizeBytes, e.height)] = e
            byKey[fileKey(Storage.baseName(e.uri), e.sizeBytes)] = e
        }
        existing.forEach { track(it) }

        var added = 0
        var updated = 0
        var skipped = 0
        var failed = 0
        for ((i, g) in groups.withIndex()) {
            if (RestoreState.cancel) break
            RestoreState.progress(i, groups.size, g.media.name)
            val uri = uris[g.media] ?: continue
            try {
                val json = g.meta?.let { m -> uris[m]?.let { readJson(it) } }
                val (guessChannel, guessPlaylist) = guessFromPath(g.media.folder)
                var incoming = VideoEntity(
                    uri = uri.toString(), title = baseOf(g.media.name), channel = guessChannel, playlist = guessPlaylist,
                    format = extensionOf(g.media.name), sizeBytes = g.media.size,
                    addedAt = g.media.modified.takeIf { it > 0 } ?: System.currentTimeMillis()
                )
                if (json != null) incoming = Meta.apply(json, incoming)
                val match = byUri[incoming.uri]
                    ?: byKey[identityKey(incoming.originalUrl, incoming.title, incoming.sizeBytes, incoming.height)]
                    ?: byKey[fileKey(baseOf(g.media.name), g.media.size)]
                if (match != null) {
                    if (inPlace && repair(match, incoming, json != null)) updated++ else skipped++
                    continue
                }
                val cover = g.cover?.let { uris[it] }?.let { Storage.importCover(it) }.orEmpty()
                if (inPlace) {
                    var video = Storage.inspect(incoming.copy(thumbnail = cover))
                    val id = Repo.library.add(video)
                    if (id > 0) {
                        video = video.copy(id = id)
                        added++
                        track(video)
                        // ملف بلا بيانات مرافقة: نكتبها الآن ليُسترجع كاملًا في المرة القادمة
                        if (json == null) runCatching { Sidecars.ensure(video, HashMap()) }
                    } else skipped++
                } else {
                    val copy = Storage.addToLibrary(
                        incoming.copy(uri = "", thumbnail = cover), extensionOf(g.media.name),
                        Storage.folderFor(incoming.channel, incoming.playlist), incoming.title
                    ) { Storage.input(uri) }
                    if (copy == null) skipped++ else {
                        added++
                        track(copy)
                    }
                }
            } catch (e: Exception) {
                failed++
                Repo.log("restore ${g.media.name}: ${e.message}")
            }
        }

        var avatars = 0
        for (f in files) {
            val channel = avatarChannel(f) ?: continue
            val source = uris[f] ?: continue
            val target = Avatars.file(channel)
            if (target.exists()) continue
            runCatching {
                target.parentFile?.mkdirs()
                Storage.input(source).use { input -> target.outputStream().use { input.copyTo(it, 65_536) } }
                avatars++
            }
        }
        if (avatars > 0) Avatars.refresh()

        var backup = false
        val zip = files.firstOrNull { it.folder.isEmpty() && it.name == BACKUP_NAME }
        if (inPlace && zip != null) {
            RestoreState.message = t("جارٍ استرجاع القوائم والسجلات…", "Restoring lists and history…")
            backup = runCatching { Storage.input(uris.getValue(zip)).use { Backup.restoreZip(it, replace = false) } }
                .onFailure { Repo.log("restore backup: ${it.message}") }.isSuccess
        }
        return Outcome(added, updated, skipped, avatars, failed, backup)
    }

    /** يصحّح سجلًّا موجودًا: يعيد ربطه بالملف إن تغيّر مكانه، ويكمله ببيانات الملف المرافق. */
    private suspend fun repair(match: VideoEntity, incoming: VideoEntity, hasMeta: Boolean): Boolean {
        var next = match
        if (match.uri != incoming.uri && !Storage.exists(match.uri)) next = next.copy(uri = incoming.uri)
        if (hasMeta && match.description.isBlank() && match.originalUrl.isBlank()) next = Meta.fill(next, incoming)
        if (next == match) return false
        Repo.library.update(next)
        if (next.uri != match.uri) {
            Repo.library.moveFavorites(match.uri, next.uri)
            Repo.library.moveHistory(match.uri, next.uri)
        }
        return true
    }

    private fun summary(r: Outcome, inPlace: Boolean): String {
        val lines = mutableListOf(
            if (inPlace) t("أُضيف إلى المكتبة: ${r.added}", "Added to library: ${r.added}")
            else t("أُضيف (منسوخ ومرتب): ${r.added}", "Added (copied and organized): ${r.added}"),
            t("موجود من قبل (لم يتكرر): ${r.skipped}", "Already present (not duplicated): ${r.skipped}")
        )
        if (r.updated > 0) lines += t("حُدّث: ${r.updated}", "Updated: ${r.updated}")
        if (r.avatars > 0) lines += t("صور قنوات: ${r.avatars}", "Channel pictures: ${r.avatars}")
        if (r.backup) lines += t("استُرجعت القوائم وسجل البحث والمفضلة من النسخة داخل المجلد", "Lists, search history and favorites restored from the folder backup")
        if (r.failed > 0) lines += t("تعذر: ${r.failed} (التفاصيل في السجل)", "Failed: ${r.failed} (see log)")
        if (r.added == 0 && r.skipped == 0 && r.updated == 0) lines += t("لم أجد فيديوهات في هذا المجلد.", "No videos found in this folder.")
        return lines.joinToString("\n")
    }

    /**
     * يبدأ الاسترجاع من مجلد اختاره المستخدم.
     * inPlace = true: المجلد هو مكتبته نفسها (تبقى الملفات مكانها ويُبنى سجلها).
     * inPlace = false: مجلد من الخارج يُنسخ ما فيه إلى المكتبة مرتبًا بلا تكرار.
     */
    fun start(tree: Uri, inPlace: Boolean) {
        if (RestoreState.running) {
            toast(t("هناك عملية جارية بالفعل", "Another operation is running"))
            return
        }
        RestoreState.begin(if (inPlace) t("استرجاع المكتبة من المجلد", "Restoring library from folder") else t("إضافة مجلد من الخارج", "Adding an outside folder"))
        io {
            val oldTree = Repo.get("rootTree", "")
            val oldSub = Repo.get("rootSub", "")
            try {
                val top = Fs.docUri(tree)
                var scanRoot = top
                var sub = ""
                if (!Fs.name(top).equals("YouTube", true)) {
                    Fs.children(top).firstOrNull { it.dir && it.name.equals("YouTube", true) }?.let { scanRoot = it.uri; sub = it.name }
                }
                if (inPlace) {
                    Repo.set("rootTree", tree.toString())
                    Repo.set("rootSub", sub)
                }
                val result = scan(scanRoot, inPlace)
                RestoreState.finish(summary(result, inPlace))
            } catch (e: Exception) {
                Repo.log("restore: ${e.stackTraceToString().take(800)}")
                if (inPlace) {
                    Repo.set("rootTree", oldTree)
                    Repo.set("rootSub", oldSub)
                }
                RestoreState.finish(t("تعذر إكمال العملية: ", "Could not finish: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
            }
        }
    }

    /** عند فتح تطبيق بمكتبة فارغة: يبحث تلقائيًا في مجلد المكتبة الحالي عن فيديوهات قديمة. */
    suspend fun auto() {
        if (!Repo.flag("autoScan", true) || RestoreState.running) return
        if (Repo.library.all().isNotEmpty()) return
        val root = runCatching { Storage.root() }.getOrNull() ?: return
        RestoreState.begin(t("استرجاع المكتبة", "Restoring library"), show = false)
        try {
            val result = scan(root.uri, true)
            RestoreState.finish("")
            if (result.added > 0) toast(t("تم استرجاع ${result.added} فيديو من مجلد المكتبة", "Restored ${result.added} videos from the library folder"))
        } catch (e: Exception) {
            RestoreState.finish("")
            Repo.log("auto restore: ${e.message}")
        }
    }

    /** يكتب بيانات كل فيديو في المكتبة وصور القنوات داخل المجلد، ليُسترجع كل شيء بعد إعادة التثبيت. */
    suspend fun syncAll(show: Boolean): Int {
        if (RestoreState.running) return -1
        RestoreState.begin(t("حفظ بيانات المكتبة داخل المجلد", "Saving library data into the folder"), show)
        var saved = 0
        try {
            val all = Repo.library.all()
            val listing = HashMap<Uri, Map<String, Fs.Entry>>()
            for ((i, v) in all.withIndex()) {
                if (RestoreState.cancel) break
                RestoreState.progress(i, all.size, v.title)
                if (!Storage.exists(v.uri)) continue
                if (runCatching { Sidecars.ensure(v, listing) }.getOrDefault(false)) saved++
            }
            all.map { it.channel }.filter { it.isNotBlank() }.distinct().forEach { Sidecars.avatar(it) }
            runCatching { Backup.writeFolderZip(force = true) }.onFailure { Repo.log("folder backup: ${it.message}") }
            RestoreState.finish(t("حُفظت بيانات $saved فيديو داخل مجلد المكتبة.", "Saved data of $saved videos into the library folder."))
            if (!show && saved > 0) toast(t("حُفظت بيانات $saved فيديو داخل مجلد المكتبة لتُسترجع بعد أي إعادة تثبيت", "Saved data of $saved videos into the library folder for future reinstalls"))
        } catch (e: Exception) {
            Repo.log("sync: ${e.message}")
            RestoreState.finish(t("تعذر الحفظ: ", "Could not save: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
        }
        return saved
    }

    fun startSync() {
        io { syncAll(true) }
    }
}

class FolderPickers(val restore: () -> Unit, val addFolder: () -> Unit)

/** منتقيا المجلد: استرجاع المكتبة من مجلد YouTube، وإضافة مجلد من الخارج. */
@Composable
fun rememberFolderPickers(): FolderPickers {
    val context = LocalContext.current
    val hint = remember { DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/YouTube") }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            Restore.start(uri, inPlace = true)
        }
    }
    val addPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) Restore.start(uri, inPlace = false)
    }
    return remember(restorePicker, addPicker) { FolderPickers({ restorePicker.launch(hint) }, { addPicker.launch(null) }) }
}

@Composable
fun RestoreDialog() {
    if (!RestoreState.visible) return
    AlertDialog(
        onDismissRequest = { if (!RestoreState.running) RestoreState.visible = false },
        title = { Text(RestoreState.title) },
        text = {
            Column {
                if (RestoreState.running) {
                    if (RestoreState.total > 0) LinearProgressIndicator(
                        { (RestoreState.done.toFloat() / RestoreState.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth()
                    ) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (RestoreState.message.isNotEmpty()) Text(
                    RestoreState.message, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2
                )
                if (RestoreState.summary.isNotEmpty()) Text(RestoreState.summary, Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton({ RestoreState.visible = false }, enabled = !RestoreState.running) { Text(t("تم", "Done")) } },
        dismissButton = { if (RestoreState.running) TextButton({ RestoreState.cancel = true }) { Text(t("إيقاف", "Stop")) } }
    )
}
