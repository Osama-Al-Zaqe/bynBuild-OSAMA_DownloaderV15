package com.osama.downloader

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** عمليات على الملفات المنزّلة: قص، تحويل لـ MP3، لقطة، مشاركة. */
object Tools {
    /**
     * يقص بنسخ المسارات بدون إعادة ترميز: إما يحتفظ بالجزء المحدد، أو يحذفه ويلصق ما قبله بما بعده.
     * البداية تتراجع لأقرب إطار رئيسي قبلها (فرق ثوانٍ قليلة)، وبعد الحذف يبدأ ما بعده من أول إطار رئيسي بعد النهاية.
     */
    suspend fun cut(v: VideoEntity, startSec: Long, endSec: Long, remove: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val app = Repo.app
        val segments = keepSegments(startSec, endSec, v.durationMs / 1000, remove)
        if (segments.isEmpty()) throw IOException(t("الجزء المحدد فارغ", "The selected part is empty"))
        val ext = if (v.width == 0) "m4a" else "mp4"
        val temp = File(app.cacheDir, "cut-${System.nanoTime()}.$ext")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(app, Uri.parse(v.uri), null)
            val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var started = false
            try {
                val tracks = mutableMapOf<Int, Int>()
                var bufferSize = 1 shl 20
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) bufferSize = maxOf(bufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    extractor.selectTrack(i)
                    tracks[i] = muxer.addTrack(format)
                }
                if (tracks.isEmpty()) throw IOException(t("لا توجد مسارات قابلة للقص", "No cuttable tracks"))
                muxer.setOrientationHint(rotationOf(v.uri))
                muxer.start()
                started = true
                val buffer = ByteBuffer.allocate(bufferSize)
                val info = MediaCodec.BufferInfo()
                var offsetUs = 0L
                var written = 0
                for ((from, to) in segments) {
                    val mode = if (remove && from > 0) MediaExtractor.SEEK_TO_NEXT_SYNC else MediaExtractor.SEEK_TO_PREVIOUS_SYNC
                    extractor.seekTo(from * 1_000_000, mode)
                    var base = -1L
                    var last = offsetUs
                    while (true) {
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) break
                        val time = extractor.sampleTime
                        if (to != Long.MAX_VALUE && time > to * 1_000_000) break
                        if (base < 0) base = time
                        val out = tracks[extractor.sampleTrackIndex]
                        if (out != null) {
                            val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            val pts = offsetUs + (time - base).coerceAtLeast(0)
                            info.set(0, size, pts, flags)
                            muxer.writeSampleData(out, buffer, info)
                            written++
                            last = maxOf(last, pts)
                        }
                        extractor.advance()
                    }
                    offsetUs = last + 33_000
                }
                if (written == 0) throw IOException(t("الجزء المحدد فارغ", "The selected part is empty"))
            } finally {
                runCatching { if (started) muxer.stop() }
                muxer.release()
            }
            val range = "$startSec-$endSec"
            val label = if (remove) t("(بدون ", "(without ") + cutLabel(range) + ")" else cutLabel(range)
            val meta = v.copy(
                id = 0, title = v.title.take(60) + " " + label, thumbnail = "", sha = "", addedAt = System.currentTimeMillis(),
                originalUrl = if (v.originalUrl.startsWith("http")) v.originalUrl.substringBefore('#') + (if (remove) "#cutout=$range" else "#cut=$range") else v.originalUrl
            )
            Storage.addToLibrary(meta, ext) { temp.inputStream() } != null
        } finally {
            extractor.release()
            temp.delete()
        }
    }

    /** مدة الملف بالثواني عندما لا تكون محفوظة. */
    fun probeSeconds(v: VideoEntity): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(Repo.app, Uri.parse(v.uri))
            (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000
        } catch (e: RuntimeException) {
            0L
        } finally {
            retriever.release()
        }
    }

    /** إطار مصغّر عند هذا الموضع لمعاينة نقطتي القص. */
    fun previewFrame(v: VideoEntity, positionMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(Repo.app, Uri.parse(v.uri))
            val frame = retriever.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (frame == null) null
            else if (frame.width > 320) Bitmap.createScaledBitmap(frame, 320, (320f * frame.height / frame.width).toInt().coerceAtLeast(1), true)
            else frame
        } catch (e: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun rotationOf(uri: String): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(Repo.app, Uri.parse(uri))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (e: RuntimeException) {
            0
        } finally {
            retriever.release()
        }
    }

    /** يحوّل الملف إلى MP3 بنفس FFmpeg الذي يستخدمه yt-dlp في التنزيل. */
    suspend fun toMp3(v: VideoEntity): Boolean = withContext(Dispatchers.IO) {
        val app = Repo.app
        Engine.init()
        val dir = File(app.cacheDir, "convert").apply { deleteRecursively(); mkdirs() }
        try {
            val input = File(dir, "in." + v.format.ifBlank { "mp4" })
            val stream = app.contentResolver.openInputStream(Uri.parse(v.uri)) ?: throw IOException(t("تعذر فتح الملف", "Cannot open file"))
            stream.use { source -> input.outputStream().use { source.copyTo(it) } }
            val request = YoutubeDLRequest("file://" + input.absolutePath)
            request.addOption("--enable-file-urls")
            request.addOption("-x")
            request.addOption("--audio-format", "mp3")
            request.addOption("--audio-quality", "2")
            request.addOption("--no-playlist")
            request.addOption("--no-mtime")
            request.addOption("--cache-dir", File(app.cacheDir, "yt-dlp").absolutePath)
            request.addOption("-o", File(dir, "out.%(ext)s").absolutePath)
            try {
                YoutubeDL.getInstance().execute(request)
            } catch (e: Exception) {
                throw IOException(Engine.message(e))
            }
            val out = File(dir, "out.mp3")
            if (!out.exists() || out.length() == 0L) throw IOException(t("لم يُنتج ملف MP3", "No MP3 produced"))
            val meta = v.copy(
                id = 0, title = v.title.take(70) + " - MP3", thumbnail = "", sha = "", addedAt = System.currentTimeMillis(),
                originalUrl = if (v.originalUrl.startsWith("http")) v.originalUrl.substringBefore('#') + "#audio" else v.originalUrl
            )
            Storage.addToLibrary(meta, "mp3") { out.inputStream() } != null
        } finally {
            dir.deleteRecursively()
        }
    }

    /** يحفظ الإطار الموجود عند هذا الموضع كصورة في معرض الجهاز. */
    suspend fun saveFrame(v: VideoEntity, positionMs: Long): Unit = withContext(Dispatchers.IO) {
        val app = Repo.app
        val retriever = MediaMetadataRetriever()
        var captured: Bitmap? = null
        try {
            retriever.setDataSource(app, Uri.parse(v.uri))
            captured = retriever.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        } finally {
            retriever.release()
        }
        val frame = captured ?: throw IOException(t("تعذر التقاط الإطار", "Could not capture the frame"))
        val name = safeName(v.title).take(50) + " " + fmtTime(positionMs / 1000).replace(':', '.') + ".jpg"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/OSAMA")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException(t("تعذر إنشاء الصورة", "Could not create the image"))
            app.contentResolver.openOutputStream(uri)?.use { frame.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                ?: throw IOException(t("تعذر كتابة الصورة", "Could not write the image"))
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            app.contentResolver.update(uri, values, null, null)
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "OSAMA")
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException(t("تعذر إنشاء مجلد الصور", "Cannot create the pictures folder"))
            val file = File(dir, name)
            FileOutputStream(file).use { frame.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            MediaScannerConnection.scanFile(app, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
        }
    }

    /** مشاركة ملف أو أكثر مع تطبيق آخر. */
    fun share(context: Context, videos: List<VideoEntity>) {
        val uris = ArrayList<Uri>()
        for (v in videos) {
            val uri = Uri.parse(v.uri)
            uris += if (uri.scheme == "file") FileProvider.getUriForFile(context, "${context.packageName}.files", File(uri.path!!)) else uri
        }
        if (uris.isEmpty()) return
        val mime = when {
            videos.all { it.width == 0 } -> "audio/*"
            videos.none { it.width == 0 } -> "video/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        intent.type = mime
        val clip = ClipData.newRawUri("", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(intent, t("مشاركة", "Share")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(chooser)
        } catch (e: Exception) {
            Repo.log("share: ${e.message}")
            toast(t("تعذرت المشاركة", "Could not share"))
        }
    }
}

@Composable
private fun TimeField(value: String, label: String, modifier: Modifier, onValue: (String) -> Unit) {
    OutlinedTextField(
        value, { onValue(it.filter { c -> c.isDigit() }.take(2)) }, modifier, singleLine = true,
        label = { Text(label) }, textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

/** حقول ساعة ودقيقة وثانية لوقت واحد؛ تتحدث عند تحريك المؤشر، وتحرك المؤشر عند الكتابة. */
@Composable
private fun TimeFields(label: String, seconds: Long, withHours: Boolean, onChange: (Long) -> Unit) {
    val (h0, m0, s0) = secondsToHms(seconds)
    var h by remember { mutableStateOf(h0.toString()) }
    var m by remember { mutableStateOf(m0.toString()) }
    var s by remember { mutableStateOf(s0.toString()) }
    var emitted by remember { mutableLongStateOf(seconds) }
    LaunchedEffect(seconds) {
        if (seconds != emitted) {
            val (a, b, c) = secondsToHms(seconds)
            h = a.toString()
            m = b.toString()
            s = c.toString()
            emitted = seconds
        }
    }
    fun push() {
        val total = hmsToSeconds(h.toLongOrNull() ?: 0L, m.toLongOrNull() ?: 0L, s.toLongOrNull() ?: 0L)
        emitted = total
        onChange(total)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.width(40.dp), style = MaterialTheme.typography.bodyMedium)
        if (withHours) TimeField(h, t("س", "h"), Modifier.weight(1f)) { h = it; push() }
        TimeField(m, t("د", "m"), Modifier.weight(1f)) { m = it; push() }
        TimeField(s, t("ث", "s"), Modifier.weight(1f)) { s = it; push() }
    }
}

@Composable
private fun FramePreview(frame: Bitmap?, caption: String, time: String, modifier: Modifier) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), Alignment.Center) {
            if (frame != null) Image(frame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Text("$caption  $time", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * قص جزء من فيديو: مؤشران على شريط (البداية والنهاية) مع معاينة الإطارين،
 * وحقول ساعة/دقيقة/ثانية للكتابة المباشرة، واختيار الاحتفاظ بالجزء المحدد أو حذفه.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CutDialog(v: VideoEntity, startSeconds: Long = 0, onClose: () -> Unit) {
    var total by remember { mutableLongStateOf(v.durationMs / 1000) }
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(total) }
    var remove by remember { mutableStateOf(false) }
    var startFrame by remember { mutableStateOf<Bitmap?>(null) }
    var endFrame by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(v.id) {
        if (total <= 0) {
            total = withContext(Dispatchers.IO) { Tools.probeSeconds(v) }
            end = total
        }
        if (startSeconds in 1 until total) start = startSeconds
    }
    LaunchedEffect(start, total) {
        if (v.width > 0 && total > 0) {
            delay(250)
            startFrame = withContext(Dispatchers.IO) { Tools.previewFrame(v, start * 1000) }
        }
    }
    LaunchedEffect(end, total) {
        if (v.width > 0 && total > 0) {
            delay(250)
            endFrame = withContext(Dispatchers.IO) { Tools.previewFrame(v, (end - 1).coerceAtLeast(0L) * 1000) }
        }
    }
    val valid = total > 0 && end > start && keepSegments(start, end, total, remove).isNotEmpty()
    val resultSeconds = if (remove) total - (end - start) else end - start
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("قص جزء من الفيديو", "Cut part of the video")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (total <= 0) Text(t("تعذر قراءة مدة هذا الملف", "Could not read this file's length"), color = MaterialTheme.colorScheme.error)
                else {
                    Text(t("المدة الكلية: ", "Total length: ") + fmtTime(total), style = MaterialTheme.typography.bodySmall)
                    if (v.width > 0) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FramePreview(startFrame, t("البداية", "Start"), fmtTime(start), Modifier.weight(1f))
                        FramePreview(endFrame, t("النهاية", "End"), fmtTime(end), Modifier.weight(1f))
                    }
                    // الشريط يُرسم دائمًا من اليسار لليمين كالمشغّل
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        RangeSlider(
                            value = start.toFloat()..end.toFloat(),
                            onValueChange = { range ->
                                val a = range.start.roundToLong()
                                val b = range.endInclusive.roundToLong()
                                if (b - a >= 1) {
                                    start = a
                                    end = b
                                }
                            },
                            valueRange = 0f..total.toFloat()
                        )
                    }
                    TimeFields(t("من", "From"), start, total >= 3600) { start = it.coerceIn(0L, (end - 1).coerceAtLeast(0L)) }
                    TimeFields(t("إلى", "To"), end, total >= 3600) { end = it.coerceIn(start + 1, total) }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!remove, { remove = false }, { Text(t("احتفظ بالجزء المحدد", "Keep selected")) })
                        FilterChip(remove, { remove = true }, { Text(t("احذف الجزء المحدد", "Remove selected")) })
                    }
                    Text(
                        if (valid) t("طول الناتج: ", "Result length: ") + fmtTime(resultSeconds) else t("المدى غير صحيح", "Invalid range"),
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = if (valid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                    )
                    Text(
                        t(
                            "يُحفظ كملف جديد دون إعادة ترميز (سريع)، وقد تتحرك نقطة القص ثوانيَ قليلة لأقرب إطار رئيسي.",
                            "Saved as a new file without re-encoding (fast); the cut point may shift a few seconds to the nearest keyframe."
                        ),
                        Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val a = start
                val b = end
                val deleting = remove
                onClose()
                toast(t("جارٍ القص…", "Cutting…"))
                io {
                    val created = try {
                        Tools.cut(v, a, b, deleting)
                    } catch (e: Exception) {
                        Repo.log("cut: ${e.message}")
                        toast(t("تعذر القص: ", "Cut failed: ") + explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar"))
                        return@io
                    }
                    toast(if (created) t("تم القص وأُضيف للمكتبة", "Cut saved to the library") else t("الملف موجود من قبل", "File already exists"))
                }
            }) { Text(t("قص", "Cut")) }
        },
        dismissButton = { TextButton(onClose) { Text(t("إلغاء", "Cancel")) } }
    )
}

/** يحوّل الفيديو إلى MP3 ويعرض النتيجة. */
fun convertToMp3(v: VideoEntity) {
    toast(t("جارٍ التحويل إلى MP3…", "Converting to MP3…"))
    io {
        val created = try {
            Tools.toMp3(v)
        } catch (e: Exception) {
            Repo.log("mp3: ${e.message}")
            toast(t("تعذر التحويل: ", "Conversion failed: ") + explainError(e.message ?: e.javaClass.simpleName, Repo.get("lang", "ar") == "ar"))
            return@io
        }
        toast(if (created) t("تم التحويل وأُضيف للمكتبة", "Converted and added to the library") else t("الملف موجود من قبل", "File already exists"))
    }
}

/** عنصر واحد للصوت: استخراج M4A فوري (للفيديو) أو تحويل إلى MP3. */
fun audioAvailable(v: VideoEntity) = v.width > 0 || v.format != "mp3"

@Composable
fun AudioFormatDialog(v: VideoEntity, onClose: () -> Unit) {
    val options = mutableListOf<Pair<String, String>>()
    if (v.width > 0) options += "m4a" to t("M4A — فوري، بلا إعادة ترميز", "M4A — instant, no re-encoding")
    if (v.format != "mp3") options += "mp3" to t("MP3 — أوسع توافقًا، أبطأ", "MP3 — most compatible, slower")
    ChoiceDialog(t("استخراج الصوت", "Extract audio"), options, "", onClose) { key ->
        if (key == "m4a") io { Storage.extractAudio(v) } else convertToMp3(v)
    }
}

/** نافذة اختيار واحد من قائمة. */
@Composable
fun ChoiceDialog(
    title: String, options: List<Pair<String, String>>, selected: String, onClose: () -> Unit,
    closeOnPick: Boolean = true, onPick: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (key, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(key == selected, onClick = { if (closeOnPick) onClose(); onPick(key) }, role = Role.RadioButton)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(key == selected, null, Modifier.size(24.dp))
                        Text(label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(t("إغلاق", "Close")) } }
    )
}
