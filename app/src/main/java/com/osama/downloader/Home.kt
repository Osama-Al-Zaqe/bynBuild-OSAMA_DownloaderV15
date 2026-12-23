package com.osama.downloader

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun statusText(status: String) = when (status) {
    St.QUEUED -> t("في الانتظار", "Queued")
    St.RUNNING -> t("جارٍ التنزيل", "Downloading")
    St.PAUSED -> t("متوقف", "Paused")
    St.COMPLETED -> t("مكتمل", "Completed")
    else -> t("فشل", "Failed")
}

private data class Check(val name: String, val ok: Boolean, val detail: String, val critical: Boolean = true)

/** فحص حقيقي للإنترنت والتخزين والإشعارات، والمحرك ويوتيوب في الفحص الكامل. */
private suspend fun systemCheck(context: Context, full: Boolean): List<Check> = withContext(Dispatchers.IO) {
    val online = Net.online(context)
    val writable = runCatching { Storage.root().canWrite() }.getOrDefault(false)
    val free = Storage.freeBytes()
    val notes = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val list = mutableListOf(
        Check(
            t("الإنترنت", "Internet"), online,
            if (online) t("متصل", "Connected") else t("لا يوجد اتصال بالإنترنت", "No internet connection")
        ),
        Check(
            t("مجلد المكتبة", "Library folder"), writable,
            if (writable) t("قابل للكتابة", "Writable") else t("تعذرت الكتابة في مجلد المكتبة", "Library folder is not writable")
        ),
        Check(t("المساحة المتاحة", "Free space"), free > 500L * 1024 * 1024, fmtBytes(free)),
        Check(
            t("الإشعارات", "Notifications"), notes,
            if (notes) t("مفعلة", "Enabled") else t("معطلة من إعدادات النظام", "Disabled in system settings"), false
        )
    )
    if (full) {
        val engine = runCatching { Engine.init(); Engine.version() }
        list.add(
            Check(
                t("محرك التنزيل", "Download engine"), engine.isSuccess,
                engine.getOrElse { it.message ?: t("تعذر التشغيل", "Failed to start") }
            )
        )
        val reachable = online && Fast.preview("https://www.youtube.com/watch?v=jNQXAC9IVRw") != null
        list.add(
            Check(
                t("الاتصال بيوتيوب", "YouTube access"), reachable,
                if (reachable) t("يعمل", "Working") else t("تعذر الوصول", "Unreachable")
            )
        )
        val all = Repo.library.all()
        list.add(Check(t("المكتبة", "Library"), true, "${all.size} • ${fmtBytes(all.sumOf { it.sizeBytes })}", false))
    }
    list
}

@Composable
private fun TopBar() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    var online by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            online = Net.online(context)
            delay(3000)
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("OSAMA", fontSize = 26.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold)
                Text("YOUTUBE DOWNLOADER", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            Icon(Icons.Default.Bolt, null, Modifier.padding(start = 6.dp).size(34.dp), tint = colors.primary)
            Spacer(Modifier.weight(1f))
            // مفتاح المظهر
            Row(
                Modifier.size(width = 64.dp, height = 40.dp).clip(CircleShape).background(colors.surfaceVariant)
                    .clickable { io { Repo.set("theme", if (dark) "light" else "dark") } }.padding(5.dp),
                horizontalArrangement = if (dark) Arrangement.Start else Arrangement.End
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(colors.surfaceContainerHighest), Alignment.Center) {
                    Icon(
                        if (dark) Icons.Default.LightMode else Icons.Default.DarkMode,
                        t("تغيير المظهر", "Toggle theme"), Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            // زر اللغة؛ النقطة خضراء عند توفر الإنترنت
            Box {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).border(1.dp, colors.outlineVariant, CircleShape)
                        .clickable { io { Repo.set("lang", if (Repo.get("lang", "ar") == "ar") "en" else "ar") } },
                    Alignment.Center
                ) { Icon(Icons.Default.Language, t("English", "العربية"), tint = colors.secondary) }
                Box(
                    Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape)
                        .background(if (online) colors.tertiary else colors.error)
                )
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, icon: ImageVector, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Column {
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        Icon(icon, null, tint = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun Shortcut(name: String, icon: ImageVector, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Panel(modifier, onClick = onClick, padding = 12) {
        Icon(icon, null, Modifier.align(Alignment.End).size(30.dp), tint = tint)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

private var homeLink by mutableStateOf("")
private var homeQuery by mutableStateOf("")

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val settings by Repo.settings.collectAsState()
    val rows by remember { Repo.downloads.rows() }.collectAsState(emptyList())
    val speed = rows.filter { it.d.status == St.RUNNING }.sumOf { it.d.speed }
    val active = rows.count { it.d.status == St.RUNNING || it.d.status == St.QUEUED }
    val recent = Recents.links(settings)

    var clearRecent by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf<List<Check>?>(null) }
    var report by remember { mutableStateOf<List<Check>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(settings["tree"], now) { quick = systemCheck(context, false) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }

    fun analyze() {
        if (homeLink.lines().none { Links.normalize(it) != null }) toast(t("ألصق رابطًا صحيحًا أولًا", "Paste a valid link first"))
        else Nav.add(homeLink.trim())
    }
    fun quickDownload() {
        val links = homeLink.lines().mapNotNull { Links.normalize(it) }.distinct()
        if (links.isEmpty()) { toast(t("ألصق رابطًا صحيحًا أولًا", "Paste a valid link first")); return }
        scope.launch {
            var started = 0
            var existing = 0
            var other = 0
            var lastKey = ""
            for (link in links) {
                val result = withContext(Dispatchers.IO) { QuickDownload.start(link) }
                if (result == null) other++
                else {
                    lastKey = result.second
                    when (result.first) {
                        Added.NEW, Added.RESUMED -> started++
                        Added.EXISTS -> existing++
                        Added.IN_QUEUE -> {}
                    }
                }
            }
            when {
                links.size == 1 && existing == 1 -> {
                    // موجود من قبل: نفتح الإضافة ليختار (إلغاء/نسخة ثانية/استبدال)
                    toast(t("الفيديو موجود من قبل", "This video is already saved"))
                    Nav.add(links.first())
                }
                links.size == 1 && other == 1 -> {
                    toast(t("هذا الرابط ليس فيديو واحدًا: استخدم «تحليل الرابط»", "This link is not a single video: use “Analyze link”"))
                }
                else -> {
                    toast(
                        t("بدأ تنزيل $started", "Started $started") +
                            (if (lastKey.isNotEmpty()) " • " + qualityName(lastKey) else "") +
                            (if (existing > 0) t(" • $existing موجود من قبل", " • $existing already saved") else "") +
                            (if (other > 0) t(" • $other ليست فيديو مفردًا", " • $other not single videos") else "")
                    )
                    if (started > 0) homeLink = ""
                }
            }
        }
    }
    fun search(word: String) {
        if (word.isBlank()) toast(t("اكتب كلمة للبحث", "Type something to search"))
        else searchFor(word)
    }

    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TopBar()

            Panel(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant)
                                .clickable {
                                    val pasted = clipboard.getText()?.text
                                    if (pasted.isNullOrBlank()) toast(t("الحافظة فارغة", "Clipboard is empty"))
                                    else homeLink = pasted.trim()
                                }.heightIn(min = 52.dp).padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp), tint = colors.secondary)
                            Spacer(Modifier.width(4.dp))
                            Text(t("لصق", "Paste"), style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(Modifier.width(8.dp))
                        Field(
                            homeLink, { homeLink = it }, t("أدخل رابط الفيديو هنا...", "Enter video link here..."),
                            Icons.Default.Link, Modifier.weight(1f), lines = 3
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // تحليل الرابط: الأكبر وبلون التطبيق، والتنزيل السريع صغير بلون برتقالي مميز
                        ActionButton(
                            t("تحليل الرابط", "Analyze link"), Icons.Default.Search,
                            Modifier.weight(1f).heightIn(min = 58.dp)
                        ) { analyze() }
                        if (settings["showQuickDl"] != "0") {
                            Spacer(Modifier.width(8.dp))
                            Button(
                                { quickDownload() }, Modifier.width(64.dp).heightIn(min = 52.dp), shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.FlashOn, null, Modifier.size(22.dp))
                                    Text(t("سريع", "Quick"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ActionButton(t("بحث", "Search"), Icons.Default.Search, color = colors.secondary) { search(homeQuery) }
                        Spacer(Modifier.width(8.dp))
                        Field(
                            homeQuery, { homeQuery = it }, t("ابحث بكلمات مفتاحية...", "Search by keywords..."),
                            Icons.Default.Search, Modifier.weight(1f), onSearch = { search(homeQuery) }
                        )
                    }
                    RecentSearches { homeQuery = it; search(it) }
                }
            }

            Panel(Modifier.fillMaxWidth(), onClick = { Nav.select(2) }, padding = 12) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        { Nav.select(2) }, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, colors.secondary),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = colors.secondary)
                        Text(t("التنزيلات", "Downloads"), color = colors.onSurface, maxLines = 1)
                    }
                    Stat("${fmtBytes(speed)}/s", t("سرعة النقل", "Speed"), Icons.Default.Bolt, Modifier.weight(1f))
                    VerticalDivider(Modifier.height(34.dp), color = colors.outlineVariant)
                    Stat("$active", t("تنزيلات نشطة", "Active"), Icons.Default.Download, Modifier.weight(1f))
                }
            }

            if (settings["showRecent"] != "0") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(t("آخر التحليلات السريعة", "Recent analyses"), Icons.Default.OndemandVideo) }
                    if (recent.isNotEmpty()) TextButton({ clearRecent = true }) { Text(t("مسح الكل", "Clear all")) }
                }
                if (recent.isEmpty()) Text(
                    t("حلّل رابطًا ليظهر هنا", "Analyzed links show up here"),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                )
                else LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent, key = { it.url }) { item ->
                        Column(Modifier.width(148.dp).clickable { Nav.add(item.url) }) {
                            Box {
                                DurationThumb(item.thumbnail, item.seconds, Modifier.fillMaxWidth().height(84.dp))
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(26.dp).clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.55f)).clickable { Recents.removeLink(item.url) },
                                    Alignment.Center
                                ) { Icon(Icons.Default.Close, t("حذف", "Remove"), Modifier.size(16.dp), tint = Color.White) }
                            }
                            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            Text(
                                relativeTime(item.at, now, Repo.get("lang", "ar") == "ar"),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            val problem = quick?.firstOrNull { it.critical && !it.ok }
            val healthy = quick != null && problem == null
            val state = if (problem == null) colors.tertiary else Amber
            Panel(Modifier.fillMaxWidth(), border = state.copy(alpha = 0.7f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Row(
                        Modifier.clip(CircleShape).background(state.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (problem == null) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(16.dp), tint = state)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (quick == null) "…" else if (healthy) t("سليم", "Healthy") else t("تنبيه", "Warning"),
                            color = state, style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp), horizontalAlignment = Alignment.End) {
                        Text(t("فحص النظام السريع", "Quick system check"), fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                quick == null -> t("جارٍ الفحص…", "Checking…")
                                problem != null -> problem.detail
                                else -> t("جميع الأنظمة تعمل بشكل طبيعي", "All systems working normally")
                            },
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                        )
                    }
                    Box(Modifier.size(52.dp).clip(CircleShape).background(state.copy(alpha = 0.14f)), Alignment.Center) {
                        Icon(Icons.Default.Security, null, Modifier.size(28.dp), tint = colors.secondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                ActionButton(
                    if (checking) t("جارٍ الفحص…", "Checking…") else t("فحص النظام", "Check system"),
                    Icons.Default.Timeline, color = colors.secondary, enabled = !checking
                ) {
                    checking = true
                    scope.launch {
                        try {
                            val result = systemCheck(context, true)
                            report = result
                            quick = result
                        } finally {
                            checking = false
                        }
                    }
                }
            }

            SectionTitle(t("الاختصارات", "Shortcuts"), Icons.Default.GridView)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Shortcut(t("المكتبة", "Library"), Icons.Default.Folder, colors.secondary, Modifier.weight(1f)) { Nav.select(3) }
                Shortcut(t("التنزيلات", "Downloads"), Icons.Default.Download, colors.primary, Modifier.weight(1f)) { Nav.select(2) }
                Shortcut(t("الإعدادات", "Settings"), Icons.Default.Settings, Violet, Modifier.weight(1f)) { Nav.select(4) }
            }
        }
    }

    if (clearRecent) Confirm(t("مسح كل التحليلات السريعة الأخيرة؟", "Clear all recent quick analyses?"), { clearRecent = false }) { Recents.clearLinks() }
    report?.let { checks ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text(t("نتيجة فحص النظام", "System check")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    checks.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (c.ok) Icons.Default.CheckCircle else Icons.Default.Warning, null,
                                tint = if (c.ok) colors.tertiary else Amber
                            )
                            Column(Modifier.padding(horizontal = 10.dp)) {
                                Text(c.name, fontWeight = FontWeight.Bold)
                                Text(c.detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ report = null }) { Text(t("إغلاق", "Close")) } }
        )
    }
}

fun stageText(stage: String) = when (stage) {
    "video" -> t("تنزيل الفيديو", "Downloading video")
    "audio" -> t("تنزيل الصوت", "Downloading audio")
    "merge" -> t("دمج الصوت مع الفيديو", "Merging audio and video")
    "convert" -> t("تحويل الصوت", "Converting audio")
    "cut" -> t("تنزيل الجزء المحدد", "Downloading the selected part")
    "extras" -> t("تنزيل الملفات المرافقة", "Downloading extras")
    else -> t("جارٍ تجهيز الفيديو (قد يستغرق ثوانٍ)", "Preparing the video (may take a few seconds)")
}

@Composable
fun DownloadsScreen() {
    val all by remember { Repo.downloads.rows() }.collectAsState(emptyList())
    val settings by Repo.settings.collectAsState()
    val paused = settings["queuePaused"] == "1"
    var history by rememberSaveable { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val rows = if (history) all.filter { it.d.status == St.COMPLETED }.sortedByDescending { it.d.createdAt }
    else all.filter { it.d.status != St.COMPLETED }

    Column(Modifier.fillMaxSize()) {
        Header(t("التنزيلات", "Downloads")) {
            IconButton({ io { Downloads.setQueuePaused(!paused) } }) {
                Icon(
                    if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    if (paused) t("تشغيل القائمة", "Start queue") else t("إيقاف القائمة", "Pause queue")
                )
            }
            IconButton({ Nav.add("") }) { Icon(Icons.Default.Add, t("إضافة رابط", "Add link")) }
        }
        Chips(listOf(false to t("القائمة", "Queue"), true to t("سجل التنزيلات", "History")), history) { history = it }
        if (history) {
            if (rows.isNotEmpty()) TextButton({ clear = true }) { Text(t("مسح السجل", "Clear history")) }
        } else {
            if (paused) Text(t("القائمة متوقفة", "Queue is paused"), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
            Text(t("التنزيلات المتزامنة", "Concurrent downloads"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            Chips((1..12).map { it.toString() to it.toString() }, settings["concurrent"] ?: "2") { io { Repo.set("concurrent", it) } }
        }
        if (rows.isEmpty()) Empty(
            if (history) t("السجل فارغ", "No history yet")
            else t("ألصق رابطًا أو ابحث من قسم البحث", "Paste a link or use Search")
        )
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(rows, key = { _, row -> row.d.id }) { i, row ->
                DownloadCard(row) { delta ->
                    val other = rows.getOrNull(i + delta) ?: return@DownloadCard
                    io {
                        Repo.downloads.setQueue(QueueEntity(row.d.id, other.priority, other.position))
                        Repo.downloads.setQueue(QueueEntity(other.d.id, row.priority, row.position))
                    }
                }
            }
        }
    }
    if (clear) Confirm(t("مسح سجل التنزيلات؟ (الملفات لا تُحذف)", "Clear history? (files are kept)"), { clear = false }) {
        io { Downloads.clearHistory() }
    }
}

@Composable
private fun DownloadCard(row: DownloadRow, move: (Int) -> Unit) {
    val d = row.d
    var confirm by remember { mutableStateOf(false) }
    fun priority(p: Int) { io { Repo.downloads.setQueue(QueueEntity(d.id, p, row.position)) } }
    Panel(Modifier.fillMaxWidth(), padding = 0) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb(d.thumbnail, Modifier.size(88.dp, 52.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(d.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val mark = when (row.priority) { 2 -> " ▲"; 0 -> " ▼"; else -> "" }
                    Text("${statusText(d.status)} • ${d.quality}$mark", style = MaterialTheme.typography.bodySmall)
                }
                if (d.status != St.COMPLETED) Menu(
                    listOf(
                        t("أولوية عالية", "High priority") to { priority(2) },
                        t("أولوية عادية", "Normal priority") to { priority(1) },
                        t("أولوية منخفضة", "Low priority") to { priority(0) },
                        t("تحريك لأعلى", "Move up") to { move(-1) },
                        t("تحريك لأسفل", "Move down") to { move(1) }
                    )
                )
            }
            if (d.status != St.COMPLETED) {
                val modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                if (d.total > 0) LinearProgressIndicator(progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) }, modifier = modifier)
                else if (d.status == St.RUNNING) LinearProgressIndicator(modifier)
                var info = ""
                if (d.total > 0) info = "${d.done * 100 / d.total}% • ${fmtBytes(d.done)} / ${fmtBytes(d.total)}"
                if (d.status == St.RUNNING) {
                    if (d.speed > 0) info += " • ${fmtBytes(d.speed)}/s"
                    if (d.speed > 0 && d.total > d.done) info += " • ${t("المتبقي", "ETA")} ${fmtTime((d.total - d.done) / d.speed)}"
                    Text(stageText(d.stage), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
                if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    fmtDate(d.createdAt) + if (d.total > 0) " • ${fmtBytes(d.total)}" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (d.error.isNotEmpty()) Text(d.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (d.status) {
                    St.RUNNING, St.QUEUED -> TextButton({ io { Downloads.pause(d.id) } }) { Text(t("إيقاف مؤقت", "Pause")) }
                    St.PAUSED -> TextButton({ io { Downloads.resume(d.id) } }) { Text(t("استكمال", "Resume")) }
                    St.FAILED -> TextButton({ io { Downloads.resume(d.id) } }) { Text(t("إعادة المحاولة", "Retry")) }
                    else -> if (d.mediaUrl != "extras") TextButton({
                        io {
                            val video = Repo.library.byUrl(d.url).firstOrNull { Storage.exists(it.uri) }
                            if (video == null) toast(t("الملف غير موجود في المكتبة", "File not found in library"))
                            else openVideo(video)
                        }
                    }) { Text(t("تشغيل", "Play")) }
                }
                TextButton({ confirm = true }) {
                    Text(if (d.status == St.COMPLETED) t("إزالة من السجل", "Remove entry") else t("إلغاء التنزيل", "Cancel"))
                }
            }
        }
    }
    if (confirm) Confirm(
        if (d.status == St.COMPLETED) t("إزالة من السجل؟ (الملف لا يُحذف)", "Remove entry? (file is kept)")
        else t("إلغاء التنزيل وحذف الجزء المحمّل؟", "Cancel and delete the partial file?"),
        { confirm = false }
    ) { io { Downloads.remove(d.id) } }
}

private val pickableLangs = listOf("ar", "en", "fr", "es", "de", "tr", "ru", "pt", "it", "hi", "ur", "fa", "id", "ja", "ko", "zh")

/** خيارات الملفات المرافقة، ومعها لغات الترجمة والصوت لهذا الفيديو (تتجاوز الإعدادات العامة). */
@Composable
fun ExtrasChecks(selected: Set<String>, onChange: (Set<String>) -> Unit) {
    val subSel = extraLangs(selected, "sl") ?: cleanLangList(Repo.get("subLangs", "ar,en"))
    val audioSel = extraLangs(selected, "al") ?: cleanLangList(Repo.get("audioLangs", ""))
    fun setLangs(key: String, langs: List<String>) = onChange(selected.filterNot { it.startsWith("$key:") }.toSet() + langToken(key, langs))

    @Composable
    fun LangChips(current: List<String>, key: String) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pickableLangs.forEach { code ->
                FilterChip(
                    code in current, { setLangs(key, if (code in current) current - code else current + code) },
                    label = { Text(languageName(code)) }
                )
            }
        }
    }

    Column {
        Text(t("ملفات إضافية بجوار الفيديو", "Extra files"), style = MaterialTheme.typography.titleSmall)
        listOf(
            "thumb" to t("صورة الغلاف (JPG)", "Thumbnail (JPG)"), "desc" to t("الوصف (TXT)", "Description (TXT)"),
            "subs" to t("الترجمة (SRT)", "Subtitles (SRT)"), "comments" to t("التعليقات", "Comments"),
            "json" to t("كل البيانات (JSON)", "All metadata (JSON)")
        ).forEach { (key, label) ->
            fun toggle() = onChange(if (key in selected) selected - key else selected + key)
            Row(Modifier.fillMaxWidth().clickable { toggle() }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(key in selected, { toggle() })
                Text(label)
            }
        }
        if ("subs" in selected) {
            Text(t("لغات الترجمة لهذا الفيديو", "Subtitle languages for this video"), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
            LangChips(subSel, "sl")
        }
        Text(t("صوت بلغات أخرى (إن توفر دبلجة)", "Other audio languages (if dubbed)"), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
        LangChips(audioSel, "al")
        Text(
            t("يُحفظ مع الفيديو في ملف mkv، وتختاره من إعدادات الفيديو في المشغّل.", "Saved with the video in an mkv file; pick it in the player's video settings."),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

