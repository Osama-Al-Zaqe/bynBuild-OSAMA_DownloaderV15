package com.osama.downloader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun sectionTitle(key: String) = when (key) {
    "general" -> t("عام", "General")
    "appearance" -> t("المظهر", "Appearance")
    "download" -> t("التنزيل", "Downloads")
    "extras" -> t("الملفات المرافقة", "Extra files")
    "player" -> t("المشغل", "Player")
    "library" -> t("المكتبة", "Library")
    "engine" -> t("محرك التنزيل", "Download engine")
    else -> t("حول التطبيق", "About")
}

private class Entry(val title: String, val subtitle: String, val icon: ImageVector, val tint: Color, val screen: Screen)

@Composable
fun MoreScreen() {
    val settings by Repo.settings.collectAsState()
    val colors = MaterialTheme.colorScheme
    fun on(name: String, default: Boolean) = (settings[name] ?: if (default) "1" else "0") == "1"
    fun state(value: Boolean) = if (value) t("مفعل", "on") else t("متوقف", "off")
    fun section(key: String, subtitle: String, icon: ImageVector, tint: Color) =
        Entry(sectionTitle(key), subtitle, icon, tint, Screen.Preferences(key))

    val groups = listOf(
        t("التطبيق", "App") to listOf(
            section("general", t("اللغة، الإشعارات، التنقل، الرئيسية", "Language, notifications, navigation, home"), Icons.Default.Settings, colors.onSurfaceVariant),
            section("appearance", t("المظهر والألوان والخطوط والحركة", "Theme, colors, fonts and motion"), Icons.Default.Palette, Violet),
            section("player", t("التشغيل، لوحة الفيديو، الحماية، الترجمة", "Playback, video panel, protection, subtitles"), Icons.Default.PlayCircleFilled, colors.primary)
        ),
        t("التنزيل", "Downloading") to listOf(
            section("download", t("الجودة: ", "Quality: ") + qualityName(settings["quality"] ?: "0") + (settings["qualityShorts"]?.takeIf { it.isNotBlank() }?.let { " • Shorts: " + qualityName(it) } ?: "") + " • " + t("Wi-Fi فقط: ", "Wi-Fi only: ") + state(on("wifiOnly", false)), Icons.Default.Download, colors.secondary),
            section("extras", t("الترجمة، التعليقات، الصوت بلغات أخرى", "Subtitles, comments, other audio languages"), Icons.Default.Subtitles, Amber),
            section("engine", "yt-dlp", Icons.Default.Construction, colors.tertiary)
        ),
        t("الملفات", "Files") to listOf(
            section("library", folderName(settings["tree"].orEmpty()), Icons.Default.VideoLibrary, colors.primary),
            Entry(t("إدارة التخزين", "Storage manager"), t("المساحة، المكررات، التنظيف", "Space, duplicates, cleanup"), Icons.Default.FolderOpen, colors.secondary, Screen.Storage),
            Entry(t("النسخ الاحتياطي", "Backup & restore"), t("تصدير واستعادة", "Export and restore"), Icons.Default.Backup, colors.tertiary, Screen.Backups)
        ),
        t("أخرى", "Other") to listOf(
            section("about", t("الإصدار، سجل الأخطاء، إعادة الضبط", "Version, error log, reset"), Icons.Default.Info, colors.onSurfaceVariant)
        )
    )
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            Header(t("الإعدادات", "Settings"))
            groups.forEach { (name, entries) ->
                GroupLabel(name)
                Panel(Modifier.fillMaxWidth().padding(horizontal = 14.dp), padding = 0) {
                    entries.forEachIndexed { i, entry ->
                        if (i > 0) HorizontalDivider(color = colors.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().clickable { Nav.open(entry.screen) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(entry.tint.copy(alpha = 0.16f), CircleShape), Alignment.Center) {
                                Icon(entry.icon, null, tint = entry.tint)
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(entry.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary
    )
}

/** مجموعة إعدادات بعنوان صغير وبطاقة. */
@Composable
private fun SettingGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    GroupLabel(title)
    Panel(Modifier.fillMaxWidth().padding(horizontal = 14.dp), padding = 0, content = content)
}

/** صف إعداد: العنوان والشرح في جهة، وعنصر التحكم في الأخرى. */
@Composable
private fun SettingRow(title: String, subtitle: String = "", onClick: (() -> Unit)? = null, control: @Composable () -> Unit = {}) {
    var modifier: Modifier = Modifier.fillMaxWidth()
    if (onClick != null) modifier = modifier.clickable(onClick = onClick)
    Row(modifier.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        control()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SettingToggle(title: String, name: String, default: Boolean, subtitle: String = "", after: () -> Unit = {}) {
    val settings by Repo.settings.collectAsState()
    val checked = (settings[name] ?: if (default) "1" else "0") == "1"
    fun set(value: Boolean) {
        io {
            Repo.set(name, if (value) "1" else "0")
            after()
        }
    }
    SettingRow(title, subtitle, { set(!checked) }) { Switch(checked, { set(it) }) }
}

@Composable
private fun SettingChoice(title: String, name: String, default: String, options: List<Pair<String, String>>) {
    val settings by Repo.settings.collectAsState()
    var open by remember { mutableStateOf(false) }
    val value = settings[name] ?: default
    SettingRow(title, onClick = { open = true }) {
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    options.firstOrNull { it.first == value }?.second ?: value,
                    color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge
                )
                Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.secondary)
            }
            DropdownMenu(open, { open = false }) {
                options.forEach { (key, label) ->
                    DropdownMenuItem({ Text(label) }, { open = false; io { Repo.set(name, key) } })
                }
            }
        }
    }
}

@Composable
private fun folderPicker(): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            io {
                Repo.set("tree", uri.toString())
                Repo.set("rootTree", "")
                Repo.set("rootSub", "")
                val fixed = Storage.repairCovers(force = true)
                if (fixed > 0) toast(t("تم استرجاع $fixed غلاف", "Restored $fixed covers"))
            }
        }
    }
    return { picker.launch(null) }
}

private fun folderName(tree: String, restored: String = "") =
    if (restored.isNotEmpty()) Uri.decode(restored.substringAfterLast('/'))
    else if (tree.isEmpty()) t("التنزيلات/YouTube (أو مجلد التطبيق إن لم يتوفر الإذن)", "Downloads/YouTube (or app folder if not permitted)")
    else Uri.decode(tree.substringAfterLast('/'))

private data class Scan(val videos: List<VideoEntity>, val missing: List<VideoEntity>, val duplicates: List<VideoEntity>, val free: Long)

@Composable
fun StorageScreen() {
    val settings by Repo.settings.collectAsState()
    val chooseFolder = folderPicker()
    var version by remember { mutableIntStateOf(0) }
    var scan by remember { mutableStateOf<Scan?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    val count by remember { Repo.library.count() }.collectAsState(0)

    LaunchedEffect(version, count) {
        scan = withContext(Dispatchers.IO) {
            val all = Repo.library.all()
            val (present, missing) = all.partition { Storage.exists(it.uri) }
            val duplicates = present.filter { it.sha.isNotEmpty() }.groupBy { it.sha }.values.flatMap { it.drop(1) }
            Scan(present, missing, duplicates, Storage.freeBytes())
        }
    }
    fun perform(block: suspend () -> Unit) {
        io {
            block()
            version++
        }
    }
    fun ask(message: String, action: suspend () -> Unit) { confirm = Pair(message, action) }
    val data = scan
    Column(Modifier.fillMaxSize()) {
        Header(t("إدارة التخزين", "Storage"), back = true) {
            IconButton({ version++ }) { Icon(Icons.Default.Refresh, t("فحص", "Scan")) }
        }
        if (data == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(t("حجم الفيديوهات: ", "Videos size: ") + fmtBytes(data.videos.sumOf { it.sizeBytes }))
                Text(t("المساحة المستخدمة بالجهاز: ", "Device used: ") + fmtBytes(Storage.deviceBytes() - data.free))
                Text(t("المساحة المتاحة: ", "Free: ") + fmtBytes(data.free))
                Text(t("مجلد المكتبة: ", "Library folder: ") + folderName(settings["tree"].orEmpty(), settings["rootTree"].orEmpty()))
                OutlinedButton(chooseFolder, Modifier.fillMaxWidth()) { Text(t("اختيار مجلد المكتبة", "Choose library folder")) }
                OutlinedButton({ perform { Repo.set("tree", ""); Repo.set("rootTree", ""); Repo.set("rootSub", "") } }, Modifier.fillMaxWidth()) {
                    Text(t("استخدام التنزيلات/YouTube الافتراضي", "Use default Downloads/YouTube"))
                }
                OutlinedButton({
                    perform { toast(t("نُقل: ", "Moved: ") + Storage.moveAll()) }
                }, Modifier.fillMaxWidth()) { Text(t("نقل الملفات إلى المجلد الحالي", "Move files to current folder")) }
                OutlinedButton({
                    perform { toast(t("تم تحرير ", "Freed ") + fmtBytes(Storage.cleanTemp())) }
                }, Modifier.fillMaxWidth()) { Text(t("تنظيف الملفات المؤقتة", "Clean temporary files")) }
                OutlinedButton({
                    ask(t("حذف ${data.duplicates.size} نسخة مكررة؟", "Delete ${data.duplicates.size} duplicates?")) {
                        data.duplicates.forEach { Storage.remove(it) }
                    }
                }, Modifier.fillMaxWidth(), enabled = data.duplicates.isNotEmpty()) {
                    Text(t("حذف المكررات", "Delete duplicates") + " (${data.duplicates.size})")
                }
                OutlinedButton({
                    ask(t("إزالة سجلات الملفات المفقودة؟", "Remove missing records?")) {
                        data.missing.forEach { Storage.remove(it, file = false) }
                    }
                }, Modifier.fillMaxWidth(), enabled = data.missing.isNotEmpty()) {
                    Text(t("إزالة المفقودة من المكتبة", "Remove missing") + " (${data.missing.size})")
                }
                data.missing.forEach { Text("⚠ ${it.title}", color = MaterialTheme.colorScheme.error) }
                data.duplicates.forEach { Text("⧉ ${it.title}") }
                Text(t("أكبر الملفات", "Largest files"), style = MaterialTheme.typography.titleMedium)
                Button({
                    val list = data.videos.filter { it.id in selected }
                    ask(t("حذف ${list.size} ملف نهائيًا؟", "Delete ${list.size} files permanently?")) {
                        list.forEach { Storage.remove(it) }
                        selected = emptySet()
                    }
                }, enabled = selected.isNotEmpty()) { Text(t("حذف المحدد", "Delete selected")) }
            }
            items(data.videos.take(30), key = { it.id }) { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(v.id in selected, { selected = if (it) selected + v.id else selected - v.id })
                    Text(v.title, Modifier.weight(1f), maxLines = 1)
                    Text(fmtBytes(v.sizeBytes))
                }
            }
        }
    }
    confirm?.let { (message, action) -> Confirm(message, { confirm = null }) { perform(action) } }
}

@Composable
fun BackupScreen() {
    val context = LocalContext.current
    var replaceConfirm by remember { mutableStateOf(false) }
    var autoConfirm by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val types = arrayOf("application/zip", "application/x-zip-compressed", "application/json", "application/octet-stream", "text/plain")

    fun restore(uri: Uri, replace: Boolean) {
        working = true
        io {
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException(t("تعذر قراءة الملف", "Cannot read file"))
                input.use { Backup.restoreAny(it, replace) }
                toast(t("تمت الاستعادة بلا تكرار", "Restore complete, no duplicates"))
            } catch (e: Exception) {
                Repo.log("restore: ${e.message}")
                toast(t("تعذرت الاستعادة: ", "Restore failed: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
            } finally {
                working = false
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            working = true
            io {
                try {
                    val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException(t("تعذرت الكتابة", "Cannot write"))
                    Backup.exportZip(out)
                    toast(t("تم إنشاء النسخة الاحتياطية", "Backup created"))
                } catch (e: Exception) {
                    Repo.log("backup: ${e.message}")
                    toast(t("تعذر إنشاء النسخة: ", "Backup failed: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
                } finally {
                    working = false
                }
            }
        }
    }
    var fullLimit by remember { mutableStateOf("1000") }
    var fullStatus by remember { mutableStateOf("") }
    var fullProgress by remember { mutableFloatStateOf(0f) }
    var receiving by remember { mutableStateOf(false) }
    val fullBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            working = true
            io {
                try {
                    val limit = when (fullLimit) { "500" -> 500_000_000L; "2000" -> 2_000_000_000L; "single" -> null; else -> 1_000_000_000L }
                    val (ok, failed) = Packages.writeFull(tree, limit) { label, p -> fullStatus = label; fullProgress = p }
                    toast(
                        if (failed == 0) t("تمت النسخة الكاملة ($ok ملفات)", "Full backup done ($ok files)")
                        else t("اكتمل $ok وفشل $failed (راجع سجل الأخطاء، وقد تنقص المساحة)", "$ok done, $failed failed (see the error log; space may be short)")
                    )
                } catch (e: Exception) {
                    Repo.log("full backup: ${e.message}")
                    toast(t("تعذرت النسخة الكاملة: ", "Full backup failed: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
                } finally {
                    fullStatus = ""
                    working = false
                }
            }
        }
    }
    // استرداد كامل بزر واحد: يختار المجلد الذي فيه النسخة، فتُستورد الأجزاء بالترتيب ثم ملف البيانات (القوائم والسجل والإعدادات)
    val fullRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            working = true
            io {
                try {
                    val parent = Fs.docUri(tree)
                    val entries = Fs.children(parent).filter { !it.dir }
                    val set = findFullBackup(entries.map { it.name })
                    if (set == null) {
                        toast(t("لم أجد نسخة كاملة في هذا المجلد (ملفات تبدأ بـ OSAMA-Full)", "No full backup found in this folder (files starting with OSAMA-Full)"))
                        return@io
                    }
                    val byName = entries.associateBy { it.name }
                    var failed = 0
                    set.parts.forEachIndexed { i, name ->
                        fullStatus = t("استيراد الجزء ${i + 1} من ${set.parts.size}", "Importing part ${i + 1} of ${set.parts.size}")
                        val ok = try { Packages.import(byName.getValue(name).uri) } catch (e: Exception) { Repo.log("full restore $name: ${e.message}"); false }
                        if (!ok) failed++
                    }
                    var dataOk = set.data == null
                    set.data?.let { name ->
                        fullStatus = t("استيراد البيانات", "Importing data")
                        dataOk = try {
                            context.contentResolver.openInputStream(byName.getValue(name).uri)?.use { Backup.restoreAny(it, false) }
                            true
                        } catch (e: Exception) {
                            Repo.log("full restore data: ${e.message}")
                            false
                        }
                    }
                    val notes = mutableListOf<String>()
                    if (set.missing.isNotEmpty()) notes += t("أجزاء ناقصة: ${set.missing.joinToString("، ")}", "Missing parts: ${set.missing.joinToString(", ")}")
                    if (failed > 0) notes += t("$failed جزء فشل", "$failed parts failed")
                    if (!dataOk) notes += t("فشل ملف البيانات", "Data file failed")
                    toast(
                        if (notes.isEmpty()) t("اكتملت استعادة النسخة الكاملة", "Full backup restored")
                        else t("اكتملت الاستعادة مع ملاحظات: ", "Restored with notes: ") + notes.joinToString("؛ ")
                    )
                } catch (e: Exception) {
                    Repo.log("full restore: ${e.message}")
                    toast(t("تعذرت الاستعادة: ", "Restore failed: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
                } finally {
                    fullStatus = ""
                    working = false
                }
            }
        }
    }
    val merge = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) restore(it, false) }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) restore(it, true) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header(t("النسخ الاحتياطي", "Backup & restore"), back = true)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(t(
                "النسخة ملف ZIP واحد يضم بيانات كل الفيديوهات والقنوات وقوائم التشغيل وسجل البحث وسجل المشاهدة والمفضلة والإعدادات، مع أغلفة الفيديوهات وصور القنوات. لا يشمل ملفات الفيديو نفسها (تبقى في مجلد YouTube وتُكتشف تلقائيًا) ولا مفتاح API. عند الاسترداد يُدمج كل شيء بلا تكرار.",
                "One ZIP with the data of all videos, channels, playlists, search history, watch history, favorites and settings, plus covers and channel pictures. Video files themselves stay in the YouTube folder and are detected automatically; the API key is not included. Restoring merges without duplicates."
            ))
            Text(
                t("نسخة تلقائية تُحفظ أيضًا داخل مجلد المكتبة باسم OSAMA-backup.zip وتُقرأ تلقائيًا عند استرجاع المجلد.",
                    "An automatic copy is also saved inside the library folder as OSAMA-backup.zip and is read automatically when you restore the folder."),
                style = MaterialTheme.typography.bodySmall
            )
            Button({ export.launch("osama-backup-${fmtDate(System.currentTimeMillis())}.zip") }, Modifier.fillMaxWidth(), enabled = !working) {
                Text(t("إنشاء نسخة احتياطية (ZIP)", "Create backup (ZIP)"))
            }
            FilledTonalButton({ merge.launch(types) }, Modifier.fillMaxWidth(), enabled = !working) { Text(t("استرداد ودمج (بلا تكرار)", "Restore and merge (no duplicates)")) }
            FilledTonalButton({ replaceConfirm = true }, Modifier.fillMaxWidth(), enabled = !working) {
                Text(t("استرداد واستبدال الإعدادات والقوائم", "Restore and replace settings and lists"))
            }
            if (Backup.autoFile().exists()) OutlinedButton({ autoConfirm = true }, Modifier.fillMaxWidth(), enabled = !working) {
                Text(t("استعادة اللقطة التلقائية ", "Restore automatic snapshot ") + fmtDate(Backup.autoFile().lastModified()))
            }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text(t("نسخة كاملة بكل شيء", "Full backup of everything"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                t(
                    "تحفظ في مجلد تختاره: ملف البيانات، وأجزاء ZIP فيها الفيديوهات نفسها مع أوصافها وترجماتها وتعليقاتها وأغلفتها وصور القنوات والمفضلة وقوائمك وإعداداتك. لا يشمل مفتاح API. تحتاج مساحة فارغة تساوي حجم المكتبة تقريبًا.",
                    "Saves into a folder you pick: the data file and ZIP parts holding the videos with their descriptions, subtitles, comments, covers, channel pictures, favorites, your lists and settings. The API key is not included. Needs free space about the size of your library."
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Chips(
                listOf("500" to t("أجزاء 500MB", "500MB parts"), "1000" to t("أجزاء 1GB", "1GB parts"), "2000" to t("أجزاء 2GB", "2GB parts")),
                fullLimit
            ) { if (!working) fullLimit = it }
            Button({ fullBackup.launch(null) }, Modifier.fillMaxWidth(), enabled = !working) { Text(t("إنشاء نسخة كاملة في مجلد", "Create full backup in a folder")) }
            if (fullStatus.isNotEmpty()) {
                Text(fullStatus, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator({ fullProgress }, Modifier.fillMaxWidth())
            }
            FilledTonalButton({ fullRestore.launch(null) }, Modifier.fillMaxWidth(), enabled = !working) {
                Text(t("استرداد نسخة كاملة (اختر المجلد الذي فيه النسخة)", "Restore a full backup (pick the folder that holds it)"))
            }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text(t("الاستقبال من جهاز آخر", "Receive from another device"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                t(
                    "افتح الاستقبال هنا، ثم من الجهاز الآخر: المكتبة ← حدّد الفيديوهات ← مشاركة ← إرسال مباشر، واضغط على أيقونة هذا الهاتف.",
                    "Open receiving here, then on the other device: Library → select videos → Share → Send directly, and tap this phone's icon."
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Button({ receiving = true }, Modifier.fillMaxWidth(), enabled = !working) {
                Icon(Icons.Default.PhoneAndroid, null)
                Text("  " + t("استقبال من جهاز آخر", "Receive from another device"))
            }
        }
    }
    if (receiving) ReceiveDialog { receiving = false }
    if (replaceConfirm) Confirm(
        t("ستُستبدل الإعدادات والقوائم والسجلات الحالية بما في النسخة (الفيديوهات لا تُحذف). متابعة؟", "Current settings, lists and history will be replaced (videos are not deleted). Continue?"),
        { replaceConfirm = false }
    ) {
        replace.launch(types)
    }
    if (autoConfirm) Confirm(t("استبدال الإعدادات والقوائم باللقطة التلقائية؟", "Replace settings and lists with the snapshot?"), { autoConfirm = false }) {
        io {
            try {
                Backup.restore(Backup.autoFile().readText(), true)
                toast(t("تمت الاستعادة", "Restore complete"))
            } catch (e: Exception) {
                toast(t("تعذرت الاستعادة: ", "Restore failed: ") + explainError(e.message, Repo.get("lang", "ar") == "ar"))
            }
        }
    }
}

@Composable
fun SettingsScreen(section: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val settings by Repo.settings.collectAsState()
    val chooseFolder = folderPicker()
    val pickers = rememberFolderPickers()
    var dialog by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }
    var updating by remember { mutableStateOf(false) }
    var engineVersion by remember { mutableStateOf("…") }
    LaunchedEffect(section) {
        if (section == "engine") engineVersion = withContext(Dispatchers.IO) { runCatching { Engine.version() }.getOrDefault("?") }
    }

    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            Header(sectionTitle(section), back = true)
            when (section) {
                "general" -> {
                SettingGroup(t("التطبيق", "App")) {
                    SettingChoice(t("اللغة", "Language"), "lang", "ar", listOf("ar" to "العربية", "en" to "English"))
                    SettingToggle(t("الإشعارات", "Notifications"), "notify", true)
                    SettingRow(t("إعدادات إشعارات النظام", "System notification settings"), onClick = {
                        val intent = if (Build.VERSION.SDK_INT >= 26) Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
                        else Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        context.startActivity(intent)
                    })
                }
                    SettingGroup(t("التنقل", "Navigation")) {
                        SettingToggle(
                            t("سحب جانبي بين التبويبات", "Swipe between tabs"), "tabSwipe", true,
                            t("يمينًا ويسارًا بين الرئيسية والبحث والتنزيلات والمكتبة", "Left/right between Home, Search, Downloads and Library")
                        )
                    }
                    SettingGroup(t("الرئيسية", "Home")) {
                        SettingToggle(
                            t("إظهار التحليلات السريعة الأخيرة", "Show recent quick analyses"), "showRecent", true,
                            t("يمكنك مسحها من الشاشة الرئيسية", "You can clear them from the home screen")
                        )
                        SettingToggle(
                            t("زر التنزيل السريع بجانب التحليل", "Quick download button beside Analyze"), "showQuickDl", true,
                            t("ينزّل الرابط فورًا بالجودة والإعدادات الافتراضية دون تحليل", "Downloads the link at once with your default quality and settings, without analyzing")
                        )
                    }
                }
                "appearance" -> AppearanceSection()
                "download" -> {
                    SettingGroup(t("الجودة والسرعة", "Quality and speed")) {
                        SettingChoice(t("الجودة الافتراضية (الفيديو العادي)", "Default quality (regular videos)"), "quality", "0", qualityKeys.map { it to qualityName(it) })
                        SettingChoice(
                            t("جودة الشورتس الافتراضية", "Default quality for Shorts"), "qualityShorts", "",
                            listOf("" to t("نفس الجودة العادية", "Same as regular")) + qualityKeys.map { it to qualityName(it) }
                        )
                        SettingToggle(
                            t("تنزيل سريع عند المشاركة", "Quick download on share"), "quickShare", true,
                            t("«مشاركة» من يوتيوب تبدأ التنزيل فورًا بالجودة الافتراضية", "Sharing a video starts downloading at the default quality")
                        )
                        SettingChoice(t("المهام المتزامنة (حتى 12)", "Concurrent downloads (up to 12)"), "concurrent", "2", (1..12).map { "$it" to "$it" })
                        if ((settings["concurrent"]?.toIntOrNull() ?: 2) > 6) Text(
                            t(
                                "تنبيه: كثرة التنزيلات المتزامنة قد تبطّئ يوتيوب أو يرفض بعض الطلبات مؤقتًا. إن ظهرت أخطاء قلّل العدد.",
                                "Note: many parallel downloads may make YouTube throttle or refuse some requests. Lower the number if errors appear."
                            ),
                            Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
                        )
                        SettingChoice(
                            t("الحد الأقصى للسرعة", "Speed limit"), "speedLimit", "0",
                            listOf("0" to t("بلا حد", "Unlimited"), "256" to "256 KB/s", "512" to "512 KB/s", "1024" to "1 MB/s", "5120" to "5 MB/s")
                        )
                    }
                    SettingGroup(t("الشبكة", "Network")) {
                        SettingToggle(t("التنزيل عبر Wi-Fi فقط", "Wi-Fi only"), "wifiOnly", false) { Downloads.restart() }
                        SettingToggle(t("استكمال التنزيلات عند فتح التطبيق", "Auto-resume downloads"), "autoResume", true)
                    }
                    SettingGroup(t("عند الفشل", "On failure")) {
                        SettingChoice(
                            t("إعادة المحاولة تلقائيًا", "Automatic retries"), "retries", "2",
                            listOf("0" to t("بدون", "None")) + (1..5).map { "$it" to t("$it مرات", "$it times") }
                        )
                    }
                    SettingGroup(t("الملفات والبحث", "Files and search")) {
                        SettingChoice(
                            t("صيغة اسم الملف", "File name format"), "nameFormat", "title",
                            listOf(
                                "title" to t("العنوان فقط", "Title only"), "channel" to t("القناة - العنوان", "Channel - title"),
                                "date" to t("التاريخ + العنوان", "Date + title")
                            )
                        )
                        SettingToggle(
                            t("حفظ الغلاف بجانب الفيديو", "Save cover next to the video"), "coverSidecar", true,
                            t("صورة بنفس اسم الفيديو، يسترجعها التطبيق بعد الاسترداد", "An image with the video's name, restored after a backup restore")
                        )
                    }
                    SettingGroup(t("متقدم", "Advanced")) {
                        SettingRow(
                            if (advanced) t("إخفاء الخيارات المتقدمة", "Hide advanced options") else t("إظهار الخيارات المتقدمة", "Show advanced options"),
                            t("أجزاء التنزيل، الصيغ، مهلة الإعادة، عدد النتائج", "Fragments, codecs, retry delay, result count"),
                            onClick = { advanced = !advanced }
                        )
                        if (advanced) {
                            SettingChoice(t("أجزاء متوازية", "Parallel fragments"), "fragments", "4", listOf("1", "4", "8").map { it to it })
                            SettingToggle(t("صيغ متوافقة (H.264 + AAC)", "Compatible codecs (H.264 + AAC)"), "compatible", true)
                            SettingChoice(
                                t("المهلة بين المحاولات", "Delay between retries"), "retryDelay", "10",
                                listOf("5" to t("5 ثوانٍ", "5 s"), "10" to t("10 ثوانٍ", "10 s"), "30" to t("30 ثانية", "30 s"), "60" to t("دقيقة", "1 min"))
                            )
                            SettingChoice(t("عدد نتائج البحث", "Search results"), "count", "20", listOf("10", "20", "30", "50").map { it to it })
                        }
                    }
                }
                "extras" -> {
                    SettingGroup(t("الملفات المرافقة", "Extra files")) {
                        SettingToggle(t("حفظ صورة الغلاف", "Save thumbnail"), "extra_thumb", false)
                        SettingToggle(t("حفظ الوصف", "Save description"), "extra_desc", false)
                        SettingToggle(t("حفظ الترجمة", "Save subtitles"), "extra_subs", false)
                        SettingToggle(t("حفظ التعليقات", "Save comments"), "extra_comments", false, t("يزيد وقت التحضير قليلًا، ولا تُحفظ مع الأجزاء المقصوصة", "Adds a little preparation time; not saved with cut parts"))
                        SettingToggle(t("حفظ البيانات JSON", "Save JSON metadata"), "extra_json", false)
                    }
                    SettingGroup(t("الترجمة", "Subtitles")) {
                        SettingChoice(
                            t("لغات الترجمة", "Subtitle languages"), "subLangs", "ar,en",
                            listOf(
                                "ar,en" to t("العربية والإنجليزية", "Arabic + English"), "ar" to "العربية", "en" to "English",
                                "ar,en,fr" to t("عربي + إنجليزي + فرنسي", "Arabic + English + French"), "ar,en,es,fr,de,tr" to t("عدة لغات", "Several languages")
                            )
                        )
                        SettingToggle(t("الترجمة التلقائية", "Auto-generated subtitles"), "autoSubs", true)
                        Text(
                            t("يمكنك اختيار لغات مختلفة لكل فيديو من نافذة التنزيل.", "You can choose different languages per video in the download dialog."),
                            Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingGroup(t("الصوت بلغات أخرى (الدبلجة)", "Other audio languages (dubbing)")) {
                        SettingChoice(
                            t("مسارات الصوت الإضافية", "Extra audio tracks"), "audioLangs", "",
                            listOf(
                                "" to t("بدون (الصوت الأصلي فقط)", "None (original audio only)"), "ar" to "العربية",
                                "en" to "English", "ar,en" to t("العربية والإنجليزية", "Arabic + English")
                            )
                        )
                        Text(
                            t(
                                "إن كان للفيديو صوت مدبلج بهذه اللغات يُحفظ معه في نفس الملف (بصيغة mkv) وتختاره من إعدادات الفيديو في المشغّل. إن لم يتوفر يُنزَّل الصوت الأصلي فقط. بعض تطبيقات المعرض لا تفتح ملفات mkv، أما مشغّل هذا التطبيق فيفتحها.",
                                "If the video has dubbed audio in these languages it is saved in the same file (mkv) and you pick it in the player's video settings. Otherwise only the original audio is downloaded. Some gallery apps cannot open mkv; this app's player can."
                            ),
                            Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingGroup(t("التعليقات", "Comments")) {
                        SettingChoice(
                            t("أقصى عدد تعليقات", "Max comments"), "commentsMax", "100",
                            listOf("50", "100", "200", "500", "1000").map { it to it }
                        )
                    }
                }
                "player" -> {
                    SettingGroup(t("التشغيل", "Playback")) {
                        SettingChoice(t("سرعة التشغيل الافتراضية", "Default speed"), "speed", "1.0", listOf("0.75", "1.0", "1.25", "1.5", "2.0").map { it to "${it}x" })
                        SettingToggle(t("تكرار الفيديو افتراضيًا", "Repeat video by default"), "loop", false)
                        SettingToggle(
                            t("تشغيل التالي تلقائيًا", "Play next automatically"), "autoNext", true,
                            t("عند الإيقاف يتوقف المشغل بعد نهاية كل فيديو", "When off, playback pauses after each video")
                        )
                        SettingChoice(
                            t("مؤقت النوم الافتراضي", "Default sleep timer"), "sleepDefault", "0",
                            listOf("0" to t("إيقاف", "Off")) + listOf(15, 30, 45, 60, 90).map { "$it" to "$it " + t("دقيقة", "min") }
                        )
                    }
                    SettingGroup(t("التحكم", "Controls")) {
                        SettingToggle(
                            t("إيماءات المشغل", "Player gestures"), "gestures", true,
                            t("ضغطتان للتقديم، وسحب للصوت والسطوع", "Double tap to seek, swipe for volume and brightness")
                        )
                        SettingChoice(
                            t("مدة التقديم والترجيع", "Seek step"), "seekSeconds", "10",
                            listOf(5, 10, 15, 30).map { "$it" to "$it " + t("ثانية", "s") }
                        )
                        SettingChoice(
                            t("حساسية الصوت والسطوع", "Volume and brightness sensitivity"), "gestureSens", "normal",
                            listOf("low" to t("منخفضة", "Low"), "normal" to t("عادية", "Normal"), "high" to t("عالية", "High"))
                        )
                    }
                    SettingGroup(t("الترجمة", "Subtitles")) {
                        SettingToggle(t("إظهار الترجمة", "Show subtitles"), "subtitles", true)
                        SettingChoice(
                            t("لغة الترجمة المفضلة", "Preferred subtitle language"), "subPref", "",
                            listOf("" to t("تلقائي", "Auto"), "ar" to "العربية", "en" to "English")
                        )
                        SettingChoice(
                            t("حجم الترجمة", "Subtitle size"), "subSize", "1.0",
                            listOf("0.8" to t("صغير", "Small"), "1.0" to t("متوسط", "Medium"), "1.4" to t("كبير", "Large"))
                        )
                        SettingChoice(
                            t("لون الترجمة", "Subtitle color"), "subColor", "white",
                            listOf("white" to t("أبيض", "White"), "yellow" to t("أصفر", "Yellow"), "cyan" to t("سماوي", "Cyan"))
                        )
                        SettingChoice(
                            t("خلفية الترجمة", "Subtitle background"), "subBg", "outline",
                            listOf("outline" to t("بدون (حدود)", "None (outline)"), "box" to t("شفافة", "Translucent"), "solid" to t("سوداء", "Solid black"))
                        )
                    }
                    SettingGroup(t("لوحة إعدادات الفيديو", "Video settings panel")) {
                        SettingToggle(
                            t("اللوحة تحت الفيديو", "Panel under the video"), "videoPanelBelow", true,
                            t(
                                "زر إعدادات الفيديو يعرض السرعة والفصول والترجمة والصوت تحت الفيديو بدل الوصف. في الشاشة الكاملة تظهر لوحة صغيرة أسفل اليمين.",
                                "The video settings button shows speed, chapters, subtitles and audio under the video instead of the description. In fullscreen a small panel appears at the bottom right."
                            )
                        )
                        SettingToggle(t("إظهار التعليقات المحفوظة", "Show saved comments"), "showComments", true)
                        SettingChoice(
                            t("لغة الصوت المفضلة", "Preferred audio language"), "audioPref", "",
                            listOf("" to t("تلقائي", "Auto"), "ar" to "العربية", "en" to "English")
                        )
                    }
                    SettingGroup(t("الحماية والراحة", "Safety and comfort")) {
                        SettingToggle(
                            t("منع الضغط بالخطأ في صفحة المشاهدة", "Accidental-tap protection on the watch page"), "watchGuard", true,
                            t("لا يتبدل الفيديو بلمسة أثناء تمرير قائمة «فيديوهات أخرى» أو بعده بلحظة", "A video will not switch from a touch while scrolling the \"More videos\" list or just after")
                        )
                        SettingChoice(
                            t("فتح فيديو من «فيديوهات أخرى»", "Opening a video from \"More videos\""), "suggestOpen", "double",
                            listOf("tap" to t("ضغطة واحدة", "Single tap"), "double" to t("ضغطتان", "Double tap"), "long" to t("ضغط مطوّل", "Long press"))
                        )
                        SettingToggle(t("زر قفل اللمس", "Touch lock button"), "showLock", true, t("يقفل الشاشة أثناء المشاهدة ويُفتح بالضغط المطوّل", "Locks the screen while watching; long-press to unlock"))
                        SettingToggle(
                            t("السحب لأسفل من الوصف يصغّر الفيديو", "Pull down from the description to minimize"), "pullMinimize", true,
                            t("اسحب لأسفل من منطقة الوصف والقائمة وهي في أعلاها فيتصغّر المشغّل", "Pull down from the description area while it is at the top to minimize the player")
                        )
                        SettingToggle(t("سحب لأعلى للشاشة الكاملة", "Swipe up for fullscreen"), "swipeFull", true, t("سحب سريع لأعلى على الفيديو", "A quick upward swipe on the video"))
                    }
                    SettingGroup(t("الشاشة", "Display")) {
                        SettingChoice(
                            t("نسبة العرض الافتراضية", "Default aspect ratio"), "aspect", "fit",
                            listOf("fit" to t("احتواء", "Fit"), "fill" to t("ملء الشاشة", "Fill"), "zoom" to t("تكبير", "Zoom"))
                        )
                        SettingToggle(t("إبقاء الشاشة مضاءة", "Keep screen on"), "keepOn", true)
                    }
                    SettingGroup(t("الخلفية والنافذة العائمة", "Background and floating window")) {
                        SettingToggle(
                            t("السماح بالتشغيل في الخلفية دائمًا", "Always allow background playback"), "background", false,
                            t(
                                "إن كان مغلقًا يتوقف الفيديو عند مغادرة التطبيق أو إطفاء الشاشة، إلا إذا ضغطت زر السماعة 🎧 في المشغّل لهذا الفيديو فقط",
                                "When off, playback pauses when you leave the app or turn the screen off, unless you press the headphones 🎧 button in the player for that video"
                            )
                        )
                        SettingToggle(
                            t("نافذة عائمة تلقائيًا", "Auto picture-in-picture"), "pip", true,
                            t("عند مغادرة التطبيق أثناء مشاهدة فيديو", "When you leave the app while watching")
                        )
                    }
                    Text(
                        t("مدة التقديم تُطبق على أزرار المشغل عند فتح فيديو جديد.", "The seek step applies to the player buttons when a new video opens."),
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                "library" -> {
                    SettingGroup(t("العرض", "Display")) {
                        SettingChoice(
                            t("شكل عرض المكتبة", "Library layout"), "libView", settings["libView"] ?: if (settings["grid"] == "0") "list" else "grid",
                            listOf(
                                "grid" to t("بطاقات كبيرة", "Large cards"), "list" to t("قائمة", "List"),
                                "compact" to t("قائمة مضغوطة", "Compact list"), "tiles" to t("مربعات (عمودان)", "Tiles (two columns)")
                            )
                        )
                        SettingChoice(
                            t("الترتيب (يُحفظ تلقائيًا)", "Sort order (saved automatically)"), "libSort", "added_desc",
                            LIB_SORTS.map { it to sortLabelFor(it) }
                        )
                        SettingChoice(
                            t("قوائم التشغيل", "Playlists"), "playlistMode", "group",
                            listOf("group" to t("بطاقة لكل قائمة", "One card per playlist"), "flat" to t("الفيديوهات منفصلة", "Videos listed separately"))
                        )
                        SettingToggle(
                            t("إظهار «قوائمي» في الكل", "Show \"My lists\" in All"), "showListsRow", true,
                            t("صف بطاقات قوائمك أعلى المكتبة", "A row of your list cards at the top of the library")
                        )
                    }
                    SettingGroup(t("الإيماءات والحماية", "Gestures and protection")) {
                        SettingToggle(
                            t("معاينة متحركة بالضغط المطوّل على الغلاف", "Long-press a cover for a live preview"), "coverPreview", true,
                            t("إن أُغلقت يحدد الضغط المطوّل الفيديو", "When off, long-pressing selects the video")
                        )
                        SettingToggle(
                            t("تحديد بإصبعين", "Two-finger select"), "twoFingerSelect", true,
                            t("حرّك إصبعين معًا فوق القائمة لتحديد عدة فيديوهات", "Drag two fingers over the list to select several videos")
                        )
                        SettingChoice(
                            t("حماية الفتح بالخطأ أثناء التمرير", "Accidental-tap protection while scrolling"), "tapGuard", "normal",
                            listOf("off" to t("بدون", "Off"), "normal" to t("عادية", "Normal"), "strong" to t("قوية", "Strong"))
                        )
                    }
                    SettingGroup(t("الصور والأغلفة", "Images and covers")) {
                        SettingToggle(
                            t("جلب صور القنوات والأغلفة الناقصة", "Fetch missing channel photos and covers"), "autoArt", true,
                            t("عند وجود إنترنت، ويستبدل اللقطات المأخوذة من الفيديو بالغلاف الأصلي عالي الجودة", "When online; also replaces frame screenshots with the original high-quality cover")
                        )
                        SettingRow(
                            t("أغلفة رُقّيت إلى الجودة الأصلية", "Covers upgraded to original quality"),
                            t("عدد الأغلفة الصغيرة القديمة التي استُبدلت بالأصلية من يوتيوب: ", "Old small covers replaced by the original from YouTube: ") + (settings["coversUpgraded"] ?: "0")
                        )
                        SettingRow(t("جلب الصور الناقصة الآن", "Fetch missing images now"), onClick = {
                            toast(t("جارٍ جلب الصور الناقصة…", "Fetching missing images…"))
                            io {
                                val n = AutoArt.run()
                                toast(if (n > 0) t("تم جلب $n صورة", "Fetched $n images") else t("لا يوجد ما يمكن جلبه الآن (تحقق من الإنترنت)", "Nothing to fetch right now (check your connection)"))
                            }
                        })
                    }
                    SettingGroup(t("الملفات", "Files")) {
                        SettingRow(t("مجلد المكتبة", "Library folder"), folderName(settings["tree"].orEmpty(), settings["rootTree"].orEmpty()), chooseFolder)
                        SettingRow(
                            t("استرجاع المكتبة من مجلد YouTube", "Restore library from YouTube folder"),
                            t("بعد حذف التطبيق وتثبيته: اختر مجلد YouTube فتعود كل الفيديوهات بأغلفتها وبياناتها وقنواتها", "After reinstalling: pick the YouTube folder to bring back every video with covers, data and channels"),
                            pickers.restore
                        )
                        SettingRow(
                            t("إضافة مجلد من الخارج", "Add an outside folder"),
                            t("يرتّب ما فيه حسب القنوات وينسخ الجديد فقط بلا تكرار", "Organizes it by channel and copies only what is new, no duplicates"),
                            pickers.addFolder
                        )
                        SettingRow(
                            t("حفظ بيانات الفيديوهات في المجلد الآن", "Save video data into the folder now"),
                            t("يكتب ملف بيانات وغلاف لكل فيديو وصورة كل قناة ونسخة احتياطية داخل مجلد المكتبة", "Writes a data file and cover per video, channel pictures and a backup inside the library folder"),
                            { Restore.startSync() }
                        )
                        SettingToggle(t("فحص المجلد تلقائيًا إن كانت المكتبة فارغة", "Scan folder automatically when library is empty"), "autoScan", true)
                        SettingToggle(t("التنظيم التلقائي للملفات", "Auto organize files"), "organize", true)
                        SettingToggle(t("اكتشاف الملفات المكررة", "Detect duplicates"), "dedupe", true)
                        SettingRow(
                            t("إعادة بناء الأغلفة", "Rebuild covers"),
                            t("يبحث عن صورة بنفس اسم كل فيديو بجانبه، وإلا يلتقط لقطة منه", "Looks for an image named like each video, otherwise grabs a frame"),
                            {
                                toast(t("جارٍ البحث عن الأغلفة…", "Looking for covers…"))
                                io {
                                    val fixed = Storage.repairCovers(force = true)
                                    toast(if (fixed > 0) t("تم استرجاع $fixed غلاف", "Restored $fixed covers") else t("لا توجد أغلفة ناقصة", "No missing covers"))
                                }
                            }
                        )
                    }
                }
                "engine" -> SettingGroup("yt-dlp") {
                    SettingRow(
                        if (updating) t("جارٍ التحديث…", "Updating…") else t("تحديث yt-dlp الآن", "Update yt-dlp now"),
                        t("الإصدار: ", "Version: ") + engineVersion,
                        {
                            if (!updating) {
                                if (!Net.online(context)) toast(t("لا يوجد اتصال بالإنترنت", "No internet connection"))
                                else {
                                    updating = true
                                    io {
                                        try {
                                            val before = Engine.version()
                                            Engine.update()
                                            engineVersion = Engine.version()
                                            toast(
                                                if (engineVersion == before) t("المحرك على أحدث إصدار بالفعل: ", "Engine is already the latest: ") + engineVersion
                                                else t("تم تحديث المحرك إلى ", "Engine updated to ") + engineVersion
                                            )
                                        } catch (e: Exception) {
                                            Repo.log("engine update: ${e.message}")
                                            toast(t("تعذر التحديث: ", "Update failed: ") + Engine.message(e))
                                        } finally {
                                            updating = false
                                        }
                                    }
                                }
                            }
                        }
                    )
                    SettingToggle(t("تحديث تلقائي يومي", "Daily auto update"), "autoUpdate", true)
                }
                else -> SettingGroup(t("حول", "About")) {
                    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
                    SettingRow(t("معلومات التطبيق", "App info"), "OSAMA YOUTUBE DOWNLOADER $version • Android ${Build.VERSION.RELEASE}")
                    SettingRow(t("تشخيص الأخطاء", "Error log"), onClick = { log = Repo.readLog(); dialog = "log" })
                    SettingRow(t("إعادة ضبط الإعدادات", "Reset settings"), onClick = { dialog = "reset" })
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    val close = { dialog = "" }
    when (dialog) {
        "log" -> AlertDialog(
            onDismissRequest = close,
            title = { Text(t("سجل الأخطاء", "Error log")) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(log.ifEmpty { t("السجل فارغ", "Log is empty") }) } },
            confirmButton = { TextButton({ clipboard.setText(AnnotatedString(log)) }) { Text(t("نسخ", "Copy")) } },
            dismissButton = { TextButton({ Repo.clearLog(); log = ""; close() }) { Text(t("مسح", "Clear")) } }
        )
        "reset" -> Confirm(t("إعادة كل الإعدادات للوضع الافتراضي؟", "Reset all settings?"), close) { io { Repo.resetSettings() } }
    }
}
