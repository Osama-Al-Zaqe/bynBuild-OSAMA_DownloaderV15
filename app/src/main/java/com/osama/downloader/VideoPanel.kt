package com.osama.downloader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** خيار مسار (ترجمة أو صوت) مع علامة الاختيار الحالي. */
class TrackChoice(val label: String, val selected: Boolean, val pick: () -> Unit)

/** زر في لوحة إعدادات الفيديو. */
class HubItem(val icon: ImageVector, val label: String, val detail: String = "", val active: Boolean = false, val action: () -> Unit)

// ---------- التعليقات المحفوظة مع الفيديو ----------

class CommentItem(val author: String, val text: String, val likes: Long, val time: Long, val reply: Boolean)

object Comments {
    private const val SUFFIX = ".comments.json"

    /** يحوّل تعليقات info.json من yt-dlp إلى ملف صغير مرتب، بحد أقصى max تعليق. */
    fun trim(info: JSONObject, max: Int): ByteArray? {
        val all = info.optJSONArray("comments") ?: return null
        val out = JSONArray()
        for (i in 0 until all.length()) {
            if (out.length() >= max) break
            val c = all.optJSONObject(i) ?: continue
            val text = c.optString("text").trim()
            if (text.isEmpty()) continue
            out.put(
                JSONObject().put("a", c.optString("author").removePrefix("@")).put("t", text).put("l", c.optLong("like_count", 0L))
                    .put("d", c.optLong("timestamp", 0L) * 1000).put("r", c.optString("parent", "root") != "root")
            )
        }
        if (out.length() == 0) return null
        return JSONObject().put("app", "osama-downloader").put("kind", "comments").put("comments", out).toString().toByteArray(Charsets.UTF_8)
    }

    fun load(video: VideoEntity): List<CommentItem> = runCatching {
        val uri = android.net.Uri.parse(video.uri)
        val parent = Fs.parentOf(uri) ?: return emptyList()
        val wanted = Fs.name(uri).substringBeforeLast('.') + SUFFIX
        val entry = Fs.children(parent).firstOrNull { it.name == wanted && !it.dir } ?: return emptyList()
        val text = Repo.app.contentResolver.openInputStream(entry.uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return emptyList()
        val array = JSONObject(text).optJSONArray("comments") ?: return emptyList()
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map {
            CommentItem(it.optString("a"), it.optString("t"), it.optLong("l"), it.optLong("d"), it.optBoolean("r"))
        }
    }.getOrDefault(emptyList())
}

@Composable
fun CommentsList(video: VideoEntity, light: Boolean, limit: Int = 40) {
    val items by produceState<List<CommentItem>?>(null, video.id) { value = withContext(Dispatchers.IO) { Comments.load(video) } }
    val text = if (light) MaterialTheme.colorScheme.onSurface else Color.White
    val dim = if (light) MaterialTheme.colorScheme.outline else Color.White.copy(alpha = 0.6f)
    var all by remember(video.id) { mutableStateOf(false) }
    val list = items
    when {
        list == null -> Text(t("جارٍ التحميل…", "Loading…"), color = dim, fontSize = 13.sp)
        list.isEmpty() -> Text(
            t("لا توجد تعليقات محفوظة مع هذا الفيديو. فعّل «حفظ التعليقات» عند التنزيل.", "No comments saved with this video. Turn on “Save comments” when downloading."),
            color = dim, fontSize = 13.sp
        )
        else -> {
            list.take(if (all) list.size else limit).forEach { c ->
                Column(Modifier.fillMaxWidth().padding(start = if (c.reply) 20.dp else 0.dp, top = 6.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.author.ifEmpty { "—" }, color = text, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f, false))
                        if (c.time > 0) Text("  " + fmtDate(c.time), color = dim, fontSize = 11.sp)
                        if (c.likes > 0) Text("  👍 " + shortCount(c.likes), color = dim, fontSize = 11.sp)
                    }
                    Text(c.text, color = text, fontSize = 13.sp)
                }
            }
            if (!all && list.size > limit) TextButton({ all = true }) { Text(t("عرض كل التعليقات (${list.size})", "Show all comments (${list.size})")) }
        }
    }
}

// ---------- لوحة صغيرة فوق الفيديو (ملء الشاشة): أزرار منظمة أسفل اليمين ----------

@Composable
fun HubPanel(title: String, items: List<HubItem>, areaHeight: Dp, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)) {
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 62.dp).width(252.dp)
                .heightIn(max = (areaHeight - 72.dp).coerceAtLeast(120.dp))
                .clip(RoundedCornerShape(16.dp)).background(Color(0xE61A1E27))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClose), Alignment.Center) {
                    Icon(Icons.Default.Close, t("إغلاق", "Close"), Modifier.size(18.dp), tint = Color.White)
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 10.dp)) {
                items.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { item -> HubButton(item, Modifier.weight(1f)) }
                        repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubButton(item: HubItem, modifier: Modifier) {
    val accent = Color(0xFF6EA8FF)
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (item.active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
            .clickable(onClick = item.action).padding(horizontal = 2.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(item.icon, null, Modifier.size(22.dp), tint = if (item.active) accent else Color.White)
        Text(
            item.label, Modifier.padding(top = 4.dp), color = Color.White, fontSize = 11.sp, maxLines = 2,
            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp
        )
        if (item.detail.isNotEmpty()) Text(item.detail, color = accent, fontSize = 10.sp, maxLines = 1)
    }
}

// ---------- لوحة إعدادات الفيديو تحت الفيديو (بدل الوصف) ----------

@Composable
private fun PanelSection(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text("  $title", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.padding(top = 8.dp)) { content() }
    }
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) scheme.primary else scheme.surface)
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = scheme.onPrimary)
        Text(
            (if (selected) " " else "") + label, color = if (selected) scheme.onPrimary else scheme.onSurface,
            fontSize = 13.sp, maxLines = 1
        )
    }
}

@Composable
private fun PillRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

class VideoPanelState(
    val speed: Float, val onSpeed: (Float) -> Unit,
    val subs: List<TrackChoice>, val subsOff: Boolean, val onSubsOff: () -> Unit, val onAddSub: () -> Unit,
    val audio: List<TrackChoice>,
    val chapters: List<Chapter>, val chapter: Int, val onChapter: (Long) -> Unit,
    val sleepMinutes: Int, val onSleep: (Int) -> Unit,
    val loop: Boolean, val onLoop: (Boolean) -> Unit,
    val resize: Int, val onResize: (Int) -> Unit,
    val volume: Float, val onVolume: (Float) -> Unit,
    val tools: List<HubItem>, val video: VideoEntity, val onClose: () -> Unit
)

@Composable
fun VideoPanel(state: VideoPanelState, modifier: Modifier = Modifier) {
    val v = state.video
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(t("إعدادات الفيديو", "Video settings"), Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            TextButton(state.onClose) { Text(t("إخفاء", "Hide")) }
        }
        PanelSection(t("سرعة التشغيل", "Playback speed"), Icons.Default.Speed) {
            Text(speedLabel(state.speed), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Slider(value = state.speed, onValueChange = { state.onSpeed(clampSpeed(it)) }, valueRange = 0.1f..4f)
            PillRow { SpeedPresets.forEach { p -> Pill(speedLabel(p), clampSpeed(state.speed) == p) { state.onSpeed(p) } } }
        }
        PanelSection(t("الترجمة", "Subtitles"), Icons.Default.ClosedCaption) {
            PillRow {
                Pill(t("إيقاف", "Off"), state.subsOff || state.subs.none { it.selected }, state.onSubsOff)
                state.subs.forEach { Pill(it.label, !state.subsOff && it.selected, it.pick) }
                Pill(t("＋ ملف ترجمة", "+ Subtitle file"), false, state.onAddSub)
            }
            if (state.subs.isEmpty()) Text(
                t("لا توجد ترجمة مع هذا الفيديو. نزّلها من خيارات التنزيل أو أضف ملفًا.", "No subtitles with this video. Download them from the download options or add a file."),
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
            )
        }
        if (state.audio.size > 1) PanelSection(t("مسار الصوت", "Audio track"), Icons.Default.Audiotrack) {
            PillRow { state.audio.forEach { Pill(it.label, it.selected, it.pick) } }
        }
        if (state.chapters.isNotEmpty()) PanelSection(t("الفصول", "Chapters"), Icons.Default.Bookmark) {
            var all by remember(v.id) { mutableStateOf(false) }
            val shown = if (all) state.chapters.size else minOf(5, state.chapters.size)
            state.chapters.take(shown).forEachIndexed { i, c ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { state.onChapter(c.startMs) }.padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        fmtTime(c.startMs / 1000), Modifier.width(56.dp), fontSize = 12.sp,
                        color = if (i == state.chapter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                    Text(
                        c.title, fontSize = 13.sp, maxLines = 2,
                        color = if (i == state.chapter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            if (state.chapters.size > 5) TextButton({ all = !all }) {
                Text(if (all) t("عرض أقل", "Show less") else t("كل الفصول (${state.chapters.size})", "All chapters (${state.chapters.size})"))
            }
        }
        PanelSection(t("التشغيل", "Playback"), Icons.Default.Tune) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("تكرار الفيديو", "Repeat video"), Modifier.weight(1f))
                Switch(state.loop, state.onLoop)
            }
            Text(t("مؤقت النوم", "Sleep timer"), Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium)
            PillRow {
                listOf(0, 15, 30, 45, 60, 90).forEach { m ->
                    Pill(if (m == 0) t("إيقاف", "Off") else "$m " + t("د", "min"), state.sleepMinutes == m) { state.onSleep(m) }
                }
            }
            Text(t("نسبة العرض", "Aspect ratio"), Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium)
            PillRow {
                listOf(
                    androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT to t("احتواء", "Fit"),
                    androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL to t("ملء", "Fill"),
                    androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM to t("تكبير", "Zoom")
                ).forEach { (mode, label) -> Pill(label, state.resize == mode) { state.onResize(mode) } }
            }
            Text(
                t("مستوى الصوت ", "Volume ") + "${(state.volume * 100).toInt()}%", Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.labelMedium
            )
            Slider(value = state.volume, onValueChange = state.onVolume)
        }
        if (state.tools.isNotEmpty()) PanelSection(t("أدوات", "Tools"), Icons.Default.Build) {
            PillRow { state.tools.forEach { tool -> Pill(tool.label, tool.active, tool.action) } }
        }
        PanelSection(t("معلومات", "Info"), Icons.Default.Info) {
            val lines = listOfNotNull(
                if (v.publishedAt > 0) t("تاريخ النشر: ", "Published: ") + fmtDate(v.publishedAt) else null,
                if (v.views > 0) t("المشاهدات: ", "Views: ") + shortCount(v.views) else null,
                if (v.likes > 0) t("الإعجابات: ", "Likes: ") + shortCount(v.likes) else null,
                if (v.commentCount > 0) t("التعليقات: ", "Comments: ") + shortCount(v.commentCount) else null,
                t("الحجم: ", "Size: ") + fmtBytes(v.sizeBytes),
                if (v.height > 0) t("الدقة: ", "Resolution: ") + "${v.width}×${v.height}" else null,
                t("أُضيف: ", "Added: ") + fmtDate(v.addedAt)
            )
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        if (Repo.flag("showComments", true)) PanelSection(t("التعليقات", "Comments"), Icons.Default.Comment) {
            CommentsList(v, light = true)
        }
    }
}
