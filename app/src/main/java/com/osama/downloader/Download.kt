package com.osama.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import org.json.JSONObject

object Notes {
    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("progress", "Progress", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("events", "Downloads", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun builder(context: Context, channel: String, icon: Int, title: String, text: String) =
        NotificationCompat.Builder(context, channel).setSmallIcon(icon).setContentTitle(title).setContentText(text)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )

    fun progress(context: Context, title: String, text: String, percent: Int): Notification =
        builder(context, "progress", android.R.drawable.stat_sys_download, title, text)
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(100, percent.coerceIn(0, 100), percent < 0).build()

    fun post(context: Context, id: Int, notification: Notification) {
        if (!Repo.flag("notify", true)) return
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            Repo.log("notification permission denied")
        }
    }

    fun event(id: Long, title: String, text: String, error: Boolean = false) {
        val icon = if (error) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done
        post(Repo.app, 100 + id.toInt(), builder(Repo.app, "events", icon, title, text).setAutoCancel(true).build())
    }
}

enum class Added { NEW, RESUMED, IN_QUEUE, EXISTS }

/** عند تنزيل فيديو موجود: ASK يعيد EXISTS، COPY يحتفظ بالقديم ويضيف نسخة، REPLACE ينزّل الجديد ثم يحذف القديم بعد نجاحه. */
enum class DupMode { ASK, COPY, REPLACE }

fun addedMessage(result: Added) = when (result) {
    Added.NEW -> t("أُضيف إلى قائمة التنزيل", "Added to queue")
    Added.RESUMED -> t("التنزيل غير مكتمل: سيُستكمل من نفس النقطة", "Incomplete download: resuming")
    Added.IN_QUEUE -> t("هذا الملف في قائمة التنزيل بالفعل", "Already in the queue")
    Added.EXISTS -> t("هذا الملف موجود من قبل", "This file already exists")
}

fun defaultExtras(): Set<String> =
    listOf("thumb", "desc", "subs", "json", "comments").filter { Repo.flag("extra_$it", false) }.toSet()

object Downloads {
    private val dao get() = Repo.downloads

    fun dir(id: Long) = File(File(Repo.app.filesDir, "partials"), "$id").apply { mkdirs() }

    suspend fun add(
        url: String, key: String, label: String, title: String, channel: String, thumbnail: String,
        folder: String, playlist: String = "", extras: Set<String> = defaultExtras(), priority: Int = 1, cut: String = "",
        dup: DupMode = DupMode.ASK
    ): Added {
        val clean = Links.videoId(url)?.let { Links.watchUrl(it) } ?: url
        // الجزء المقصوص يُعامل كملف مستقل عن الفيديو الكامل
        val typeSuffix = when {
            isAudioKey(key) -> "#audio"
            key == "extras" -> "#extras"
            else -> ""
        }
        val cutSuffix = if (cut.isEmpty() || key == "extras") "" else "#cut=$cut"
        val plain = clean + typeSuffix + cutSuffix
        val inLibrary = key != "extras" && Repo.library.byUrl(plain).any { Storage.exists(it.uri) }
        var unique = plain
        if (inLibrary && dup != DupMode.ASK) {
            // نسخة مستقلة: معرّف جديد حتى لا تختلط بالنسخة الموجودة في الطابور أو المكتبة
            unique = clean + typeSuffix + "#copy=${System.currentTimeMillis()}" + cutSuffix
            if (dup == DupMode.REPLACE) {
                Repo.library.byUrl(plain).firstOrNull { Storage.exists(it.uri) }?.let { Repo.set("replace:$unique", it.id.toString()) }
            }
        }
        val blockExisting = inLibrary && dup == DupMode.ASK
        val old = dao.byUrl(unique)
        if (old != null) {
            when (old.status) {
                St.PAUSED, St.FAILED -> { resume(old.id); return Added.RESUMED }
                St.QUEUED, St.RUNNING -> return Added.IN_QUEUE
                else -> if (blockExisting) return Added.EXISTS else remove(old.id)
            }
        } else if (blockExisting) return Added.EXISTS
        val id = dao.add(
            DownloadEntity(
                url = unique, mediaUrl = key, title = title.ifBlank { clean }, channel = channel, description = "",
                thumbnail = thumbnail, playlist = playlist, hls = false,
                ext = if (isAudioKey(key) || key == "extras") key else "mp4", quality = label, resumable = true,
                folder = if (Repo.flag("organize", true)) folder else "Download", extras = extras.joinToString(",")
            )
        )
        if (id == -1L) return Added.IN_QUEUE
        dao.setQueue(QueueEntity(id, priority, System.currentTimeMillis()))
        kick()
        return Added.NEW
    }

    /** النسخ الموجودة في المكتبة لنفس الفيديو ونوع التنزيل (لسؤال المستخدم قبل تكراره). */
    suspend fun existing(url: String, key: String, cut: String = ""): List<VideoEntity> {
        if (key == "extras") return emptyList()
        val clean = Links.videoId(url)?.let { Links.watchUrl(it) } ?: url
        val plain = clean + (if (isAudioKey(key)) "#audio" else "") + if (cut.isEmpty()) "" else "#cut=$cut"
        return Repo.library.byUrl(plain).filter { Storage.exists(it.uri) }
    }

    /** يضيف عدة فيديوهات ويعيد ملخصًا. */
    suspend fun addAll(items: List<FeedItem>, key: String, folder: String, playlist: String, extras: Set<String>): String {
        val counts = items.map {
            add(it.url, key, qualityName(key), it.title, it.channel, it.thumbnail, folder, playlist, extras)
        }.groupingBy { it }.eachCount()
        return counts.entries.joinToString("\n") { "${addedMessage(it.key)}: ${it.value}" }
    }

    fun kick() {
        if (Repo.flag("queuePaused", false)) return
        val type = if (Repo.flag("wifiOnly", false)) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<QueueWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(type).build())
            .build()
        WorkManager.getInstance(Repo.app).enqueueUniqueWork("queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun restart() {
        WorkManager.getInstance(Repo.app).cancelUniqueWork("queue")
        kick()
    }

    suspend fun pause(id: Long) = dao.setStatus(id, St.PAUSED)

    suspend fun resume(id: Long) {
        dao.setStatus(id, St.QUEUED)
        kick()
    }

    suspend fun remove(id: Long) {
        dao.delete(id)
        dao.deleteQueue(id)
        dir(id).deleteRecursively()
        NotificationManagerCompat.from(Repo.app).cancel(100 + id.toInt())
    }

    suspend fun clearHistory() {
        dao.clearHistoryQueue()
        dao.clearHistory()
    }

    suspend fun setQueuePaused(paused: Boolean) {
        Repo.set("queuePaused", if (paused) "1" else "0")
        if (!paused) restart()
    }
}

private class Stopped : Exception()

class QueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val dao get() = Repo.downloads
    private val active = ConcurrentHashMap<Long, Job>()
    @Volatile private var offline = false

    private fun foregroundInfo(notification: Notification) =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(1, notification)

    override suspend fun doWork(): Result = coroutineScope {
        dao.requeueRunning()
        if (Repo.flag("queuePaused", false) || dao.queued().isEmpty()) return@coroutineScope Result.success()
        try {
            setForeground(foregroundInfo(Notes.progress(applicationContext, t("التنزيلات", "Downloads"), "", -1)))
        } catch (e: IllegalStateException) {
            Repo.log("foreground not allowed: ${e.message}")
        }
        while (isActive && !offline) {
            active.entries.removeAll { it.value.isCompleted }
            if (!Repo.flag("queuePaused", false)) {
                val limit = Repo.get("concurrent", "2").toIntOrNull() ?: 2
                dao.queued().filter { !active.containsKey(it.id) }.take((limit - active.size).coerceAtLeast(0)).forEach { d ->
                    dao.setStatus(d.id, St.RUNNING)
                    active[d.id] = launch(Dispatchers.IO) { process(d.id) }
                }
            }
            if (active.isEmpty()) break
            updateNotification()
            delay(1000)
        }
        if (offline) {
            active.values.forEach { it.cancelAndJoin() }
            Result.retry()
        } else Result.success()
    }

    private suspend fun updateNotification() {
        val running = active.keys.mapNotNull { dao.byId(it) }
        val first = running.firstOrNull() ?: return
        val percent = if (first.total > 0) (first.done * 100 / first.total).toInt() else -1
        var text = if (percent >= 0) "$percent% • " else ""
        text += if (first.stage == "prepare" || first.stage.isEmpty()) stageText("prepare") else "${fmtBytes(first.speed)}/s"
        if (first.speed > 0 && first.total > first.done) text += " • ${fmtTime((first.total - first.done) / first.speed)}"
        val title = if (running.size > 1) "(${running.size}) ${first.title}" else first.title
        Notes.post(applicationContext, 1, Notes.progress(applicationContext, title, text, percent))
    }

    private suspend fun process(id: Long) {
        val d = dao.byId(id) ?: return
        var attempt = 0
        while (true) {
            try {
                val note = download(d)
                val latest = dao.byId(id) ?: return
                dao.update(latest.copy(status = St.COMPLETED, speed = 0, error = note, stage = "", done = latest.total))
                Downloads.dir(id).deleteRecursively()
                Notes.event(id, t("اكتمل التنزيل", "Download complete"), latest.title)
                return
            } catch (e: Stopped) {
                when (dao.status(id)) {
                    null -> Downloads.dir(id).deleteRecursively()
                    St.PAUSED -> Notes.event(id, t("توقف التنزيل", "Download paused"), d.title)
                    St.RUNNING -> dao.setStatus(id, St.QUEUED)
                }
                return
            } catch (e: CancellationException) {
                withContext(NonCancellable) { if (dao.status(id) == St.RUNNING) dao.setStatus(id, St.QUEUED) }
                throw e
            } catch (e: Exception) {
                val message = Engine.message(e)
                Repo.log("download $id: $message")
                if (!Net.online(applicationContext)) {
                    dao.setStatus(id, St.QUEUED, t("بانتظار الاتصال بالإنترنت", "Waiting for internet"))
                    offline = true
                    return
                }
                val storage = e is StorageException || message.contains("No space left")
                val maxRetries = (Repo.get("retries", "2").toIntOrNull() ?: 2).coerceIn(0, 5)
                if (!storage && attempt < maxRetries && dao.status(id) == St.RUNNING) {
                    attempt++
                    val wait = (Repo.get("retryDelay", "10").toIntOrNull() ?: 10).coerceIn(1, 300)
                    dao.setStatus(
                        id, St.RUNNING,
                        t("تعذّر التنزيل، إعادة المحاولة $attempt من $maxRetries بعد $wait ثانية", "Failed, retry $attempt of $maxRetries in ${wait}s")
                    )
                    delay(wait * 1000L)
                    if (dao.status(id) == St.RUNNING) {
                        dao.setStatus(id, St.RUNNING)
                        continue
                    }
                    return
                }
                val reason = explainError(message, Repo.get("lang", "ar") == "ar")
                dao.setStatus(id, St.FAILED, reason)
                val title = if (storage) t("مشكلة في التخزين", "Storage problem") else t("فشل التنزيل", "Download failed")
                Notes.event(id, title, d.title + ": " + reason, true)
                return
            }
        }
    }

    private fun stopRequested(status: String?) = status != St.RUNNING || Repo.flag("queuePaused", false)

    /** يشغّل yt-dlp مع تحديث التقدم الحقيقي كل ثانية، ويقتل العملية عند الإيقاف. */
    private suspend fun execute(d: DownloadEntity, request: YoutubeDLRequest, firstStage: String): Unit = coroutineScope {
        val processId = "dl${d.id}-${UUID.randomUUID()}"
        var progress = Progress(0f, 0L, 0L)
        // "prepare": yt-dlp يستخرج روابط الفيديو، ولا يبدأ التنزيل الفعلي إلا بعد أول سطر Destination
        var stage = if (firstStage == "extras") firstStage else "prepare"
        var files = 0
        val lock = Any()
        val job = async(Dispatchers.IO) {
            runCatching {
                YoutubeDL.getInstance().execute(request, processId) { _: Float, _: Long, line: String ->
                    synchronized(lock) {
                        if ((line.startsWith("[download] Destination") || line.contains("has already been downloaded")) && !isSideDownload(line)) {
                            files++
                            stage = if (files > 1 && firstStage == "video") "audio" else firstStage
                        }
                        if (line.startsWith("[Merger]")) stage = "merge"
                        if (line.startsWith("[ExtractAudio]")) stage = "convert"
                        val parsed = parseProgress(line)
                        if (parsed != null) {
                            progress = parsed
                            if (stage == "prepare") stage = firstStage
                        }
                        Unit
                    }
                }
            }
        }
        var stopped = false
        try {
            while (job.isActive) {
                delay(700)
                val status = dao.status(d.id)
                if (stopRequested(status)) {
                    stopped = true
                    YoutubeDL.getInstance().destroyProcessById(processId)
                } else {
                    val (p, s) = synchronized(lock) { progress to stage }
                    val working = s == "merge" || s == "convert"
                    dao.progress(d.id, (p.total * p.percent / 100).toLong(), p.total, if (working) 0L else p.speed, s)
                }
            }
            val result = job.await()
            if (stopped || stopRequested(dao.status(d.id))) throw Stopped()
            result.getOrThrow()
            val last = synchronized(lock) { progress }
            if (last.total > 0) dao.progress(d.id, last.total, last.total, 0L, stage)
        } finally {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }
    }

    private fun request(url: String, folder: File): YoutubeDLRequest {
        val r = YoutubeDLRequest(url)
        r.addOption("-o", File(folder, "media.%(ext)s").absolutePath)
        r.addOption("--no-playlist")
        r.addOption("--newline")
        r.addOption("--no-mtime")
        r.addOption("--socket-timeout", "30")
        r.addOption("--retries", "10")
        r.addOption("--fragment-retries", "10")
        Engine.configure(r)
        return r
    }

    /** يعيد ملاحظة تظهر في السجل. ملفات .part تبقى حتى يكمل yt-dlp من نفس النقطة. */
    private suspend fun download(d: DownloadEntity): String {
        Engine.prepare()
        val folder = Downloads.dir(d.id)
        val cut = d.url.substringAfter("#cut=", "")
        val url = d.url.substringBefore("#cut=").substringBefore("#copy=").removeSuffix("#audio").removeSuffix("#extras")
        val key = d.mediaUrl
        val extras = d.extras.split(',').toSet()

        val main = request(url, folder)
        main.addOption("--write-info-json")
        // بدون --convert-thumbnails: التحويل يعمل قبل التنزيل ويؤخر البداية عدة ثوانٍ
        main.addOption("--write-thumbnail")
        main.addOption("--concurrent-fragments", Repo.get("fragments", "4"))
        val limit = Repo.get("speedLimit", "0")
        if (limit != "0") main.addOption("--limit-rate", "${limit}K")
        when {
            key == "extras" -> main.addOption("--skip-download")
            isAudioKey(key) -> {
                main.addOption("-f", "ba/b")
                main.addOption("-x")
                main.addOption("--audio-format", key)
                main.addOption("--audio-quality", "0")
            }
            else -> {
                // لغات الصوت الإضافية (الدبلجة): من اختيار هذا الفيديو، وإلا من الإعدادات
                val audioLangs = extraLangs(extras, "al") ?: cleanLangList(Repo.get("audioLangs", ""))
                main.addOption("-f", formatWithAudioLangs(key.toIntOrNull() ?: 0, audioLangs))
                if (audioLangs.isNotEmpty()) main.addOption("--audio-multistreams")
                main.addOption("--merge-output-format", if (audioLangs.isNotEmpty()) "mkv" else "mp4/mkv")
                if (Repo.flag("compatible", true)) main.addOption("-S", "res,vcodec:h264,acodec:m4a")
            }
        }
        if (cut.isNotEmpty()) main.addOption("--download-sections", "*$cut")
        // الترجمة في نفس الطلب فلا تُرسل طلبات إضافية تُرفض بكثرة (429)؛ وإن فشلت تُكمل بقية الملفات
        val subLangs = extraLangs(extras, "sl") ?: cleanLangList(Repo.get("subLangs", "ar,en"))
        if ("subs" in extras && cut.isEmpty() && subLangs.isNotEmpty()) {
            main.addOption("--write-subs")
            if (Repo.flag("autoSubs", true)) main.addOption("--write-auto-subs")
            main.addOption("--sub-langs", subLangs.joinToString(","))
            main.addOption("--convert-subs", "srt")
            main.addOption("--sleep-subtitles", "1")
        }
        if ("comments" in extras && cut.isEmpty()) {
            val max = (Repo.get("commentsMax", "100").toIntOrNull() ?: 100).coerceIn(10, 1000)
            main.addOption("--write-comments")
            main.addOption("--extractor-args", "youtube:max_comments=$max,$max,0;comment_sort=top")
        }
        val first = when {
            cut.isNotEmpty() -> "cut"
            isAudioKey(key) -> "audio"
            key == "extras" -> "extras"
            else -> "video"
        }
        execute(d, main, first)

        var note = ""
        // توقيت الترجمة يخص الفيديو الكامل فلا تُحفظ مع الأجزاء
        // طلب ثانٍ للترجمة فقط إن لم تصل مع الطلب الأول
        if ("subs" in extras && cut.isEmpty() && subLangs.isNotEmpty() && folder.listFiles()?.none { it.extension == "srt" } == true) {
            val subs = request(url, folder)
            subs.addOption("--skip-download")
            subs.addOption("--write-subs")
            if (Repo.flag("autoSubs", true)) subs.addOption("--write-auto-subs")
            subs.addOption("--sub-langs", subLangs.joinToString(","))
            subs.addOption("--convert-subs", "srt")
            try {
                execute(d, subs, "extras")
            } catch (e: Stopped) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Repo.log("subtitles: ${Engine.message(e)}")
            }
            if (folder.listFiles()?.none { it.extension == "srt" } == true) note = t("لا توجد ترجمة متاحة", "No subtitles available")
        }
        return save(d, folder, url, key, extras, cut).ifEmpty { note }
    }

    private suspend fun save(
        d: DownloadEntity, temp: File, url: String, key: String, extras: Set<String>, cut: String
    ): String {
        val files = temp.listFiles()?.toList().orEmpty()
        val infoFile = File(temp, "media.info.json")
        val info = runCatching { JSONObject(infoFile.readText()) }.getOrDefault(JSONObject())
        var title = d.title.takeIf { it != url } ?: info.str("title").ifEmpty { Links.fileName(url) }
        if (cut.isNotEmpty() && !title.endsWith(cutLabel(cut))) title = title.take(60) + " " + cutLabel(cut)
        val channel = info.str("channel").ifEmpty { info.str("uploader") }.ifEmpty { d.channel }
        val description = info.str("description")
        dao.setTitle(d.id, title)
        val folder = folderParts(d.folder, channel)
        val cover = files.firstOrNull { it.name.startsWith("media.") && it.extension.lowercase() in COVER_EXTENSIONS } ?: File(temp, "media.jpg")

        var base = safeName(fileLabel(Repo.get("nameFormat", "title"), title, channel, info.str("upload_date")))
        var note = ""
        if (key != "extras") {
            val media = files.filter {
                it.name.startsWith("media.") && it.extension.lowercase() in MEDIA_EXTENSIONS && !it.name.contains(".temp.")
            }.maxByOrNull { it.length() } ?: throw IOException(t("لم يُنتج ملف وسائط", "No media file produced"))
            val thumbnail = if (cover.exists()) {
                val target = File(File(Repo.app.filesDir, "thumbs").apply { mkdirs() }, "${UUID.randomUUID()}.${cover.extension.lowercase()}")
                cover.copyTo(target)
                target.absolutePath
            } else d.thumbnail
            val meta = VideoEntity(
                title = title, description = description, channel = channel, originalUrl = d.url,
                thumbnail = thumbnail, playlist = d.playlist,
                publishedAt = parseUploadDate(info.str("upload_date")).takeIf { it > 0 } ?: (info.optLong("timestamp", 0L) * 1000),
                views = info.optLong("view_count", 0L), likes = info.optLong("like_count", 0L),
                commentCount = info.optLong("comment_count", 0L)
            )
            val name = fileLabel(Repo.get("nameFormat", "title"), title, channel, info.str("upload_date"))
            val added = Storage.addToLibrary(meta, media.extension.lowercase(), folder, name, allowDuplicate = "#copy=" in d.url) { media.inputStream() }
            if (added == null) note = t("الملف موجود من قبل (لم تُنشأ نسخة)", "File already exists (no copy made)")
            else {
                base = Storage.baseName(added.uri)
                // «استبدال»: بعد نجاح الجديد فقط يُحذف القديم وتنتقل إليه المفضلة والقوائم والسجل
                val replaceKey = "replace:${d.url}"
                Repo.get(replaceKey, "").toLongOrNull()?.let { oldId ->
                    try {
                        Repo.library.byId(oldId)?.let { Storage.replaceWith(it, added) }
                        note = t("استُبدلت النسخة القديمة بالجديدة", "The old copy was replaced")
                    } catch (e: Exception) {
                        Repo.log("replace old: ${e.message}")
                        note = t("اكتمل التنزيل لكن تعذر حذف النسخة القديمة", "Downloaded, but the old copy could not be removed")
                    }
                    Repo.set(replaceKey, "")
                }
            }
            if (Links.isYouTube(url)) Avatars.fetch(channel, Links.videoId(url), info.str("channel_id"))
            // صورة القناة تُحفظ أيضًا داخل مجلد القناة لتبقى بعد إعادة التثبيت
            Sidecars.avatar(channel)
        }
        if ("thumb" in extras && cover.exists() && !Repo.flag("coverSidecar", true)) Storage.sidecar(folder, base, cover.extension.lowercase()) { cover.inputStream() }
        if ("desc" in extras && description.isNotEmpty()) Storage.sidecar(folder, base, "txt") { description.byteInputStream() }
        if ("subs" in extras) files.filter { it.extension == "srt" }.forEach { srt ->
            Storage.sidecar(folder, base, srt.name.removePrefix("media.")) { srt.inputStream() }
        }
        if ("comments" in extras && cut.isEmpty()) {
            val max = (Repo.get("commentsMax", "100").toIntOrNull() ?: 100).coerceIn(10, 1000)
            val saved = Comments.trim(info, max)
            if (saved != null) Storage.sidecar(folder, base, "comments.json") { saved.inputStream() }
            else if (key != "extras") note = note.ifEmpty { t("لا توجد تعليقات متاحة", "No comments available") }
        }
        if ("json" in extras && infoFile.exists()) Storage.sidecar(folder, base, "info.json") { infoFile.inputStream() }
        return note
    }
}
