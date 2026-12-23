package com.osama.downloader

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notes.createChannels(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            Repo.log("CRASH " + e.stackTraceToString().take(3000))
            previous?.uncaughtException(thread, e)
        }
        if (!Repo.flag("autoResume", true)) runBlocking(Dispatchers.IO) { Repo.downloads.pauseAll() }
        io {
            if (Repo.downloads.rows().first().any { it.d.status == St.QUEUED || it.d.status == St.RUNNING }) Downloads.kick()
            Packages.clean()
            // مكتبة فارغة (بعد إعادة تثبيت مثلًا): يفحص مجلد المكتبة ويسترجع ما فيه تلقائيًا
            Restore.auto()
        }
        // الأعمال الثقيلة (نسخ احتياطي، مزامنة الملفات المرافقة) تتأخر قليلًا ليفتح التطبيق ويشغّل الفيديو بسرعة
        io {
            delay(20_000)
            Backup.auto()
        }
        // صور القنوات والأغلفة الناقصة تُجلب وحدها كلما وُجد إنترنت (إن لم يُغلق الإعداد)
        io {
            delay(15_000)
            while (true) {
                if (Repo.flag("autoArt", true)) AutoArt.run()
                delay(300_000)
            }
        }
        // التطبيق المحدَّث من نسخة بلا ملفات بيانات: تُكتب مرة واحدة داخل المجلد
        io {
            delay(45_000)
            if (Repo.get("sidecarsV", "") != "1" && Repo.library.all().isNotEmpty()) {
                if (Restore.syncAll(false) >= 0) Repo.set("sidecarsV", "1")
            }
        }
        // تجهيز محرك التنزيل وتحديثه مرة يوميًا (يوتيوب يتغير كثيرًا)
        io {
            try {
                delay(3_000)
                Engine.prepare()
                val last = Repo.get("lastUpdate", "0").toLongOrNull() ?: 0L
                if (Repo.flag("autoUpdate", true) && Net.online(this@App) && System.currentTimeMillis() - last > 86_400_000L) Engine.update()
            } catch (e: Exception) {
                Repo.log("engine: ${e.message}")
            }
        }
    }
}

sealed class Screen {
    data object Storage : Screen()
    data object Backups : Screen()
    data class Preferences(val section: String) : Screen()
    data class Shorts(val ids: List<Long>, val start: Int) : Screen()
    data class Source(val url: String, val name: String, val channel: Boolean) : Screen()
    data class Remote(val url: String, val title: String, val term: String = "", val playlist: Boolean = false) : Screen()
}

object Nav {
    var tab by mutableIntStateOf(0)
    val stack = mutableStateListOf<Screen>()
    var addLink by mutableStateOf<String?>(null)
    var addFolder = "Download/{channel}"
    var addPreview: FeedItem? = null
    fun add(url: String, folder: String = "Download/{channel}", preview: FeedItem? = null) {
        addFolder = folder
        addPreview = preview
        addLink = url
    }
    fun select(index: Int) { stack.clear(); tab = index }
    fun open(screen: Screen) { stack.add(screen) }
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else tab = 0 }
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) {
        val locale = Locale(base.getSharedPreferences("boot", Context.MODE_PRIVATE).getString("lang", "ar") ?: "ar")
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) share(intent)
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        share(intent)
    }

    private fun share(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (text != null) Nav.add(text) else if (stream != null) importPackage(stream)
            }
            Intent.ACTION_VIEW -> intent.data?.let { importPackage(it) }
        }
    }

    /** حزمة OSAMA وصلت بالبلوتوث أو Quick Share أو فُتحت من مدير الملفات. */
    private fun importPackage(uri: Uri) {
        toast(t("جارٍ استيراد الحزمة…", "Importing package…"))
        io {
            // بعد نجاح الاستيراد يُحذف ملف الحزمة حتى لا يبقى مكررًا في الجهاز
            if (Packages.import(uri)) {
                if (Packages.deleteSource(uri)) toast(t("حُذف ملف الحزمة", "Package file deleted"))
                else toast(t("تعذر حذف ملف الحزمة تلقائيًا، احذفه يدويًا لتوفير المساحة", "Could not delete the package file automatically; delete it manually to save space"))
            }
        }
    }
}

fun Context.activity(): ComponentActivity {
    var context = this
    while (context !is ComponentActivity && context is ContextWrapper) context = context.baseContext
    return context as ComponentActivity
}

@Composable
fun Root() {
    val settings by Repo.settings.collectAsState()
    val activity = LocalContext.current.activity()
    val lang = settings["lang"] ?: "ar"
    val startLang = remember { lang }
    LaunchedEffect(lang) { if (lang != startLang) activity.recreate() }
    val dark = when (settings["theme"]) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val wanted = listOfNotNull(
            // التخزين لأندرويد 10 فأقدم فقط، والإشعارات لأندرويد 13 فأحدث
            if (Build.VERSION.SDK_INT <= 29) Manifest.permission.WRITE_EXTERNAL_STORAGE else null,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        ).filter { ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }
    val direction = if (lang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
    val base = LocalDensity.current
    val scale = (settings["fontScale"] ?: "1.0").toFloatOrNull() ?: 1f
    CompositionLocalProvider(
        LocalLayoutDirection provides direction,
        LocalDensity provides Density(base.density, base.fontScale * scale)
    ) {
        val context = LocalContext.current
        val fontId = settings["font"] ?: "default"
        val family = remember(fontId) { fontFamilyFor(context, fontId) }
        val shapeStyle = shapeStyleOf(settings["shape"])
        val typography = remember(family, settings["fontBold"]) { appTypography(family, settings["fontBold"] == "1") }
        CompositionLocalProvider(LocalMotion provides motionOf(settings), LocalShapeStyle provides shapeStyle) {
        MaterialTheme(
            colorScheme = appColors(dark, settings["preset"] ?: "navy", settings["accent"] ?: "auto", (settings["amoled"] ?: "0") == "1"),
            typography = typography, shapes = appShapes(shapeStyle)
        ) {
            Surface(Modifier.fillMaxSize()) {
                BackHandler(Nav.stack.isNotEmpty() || Nav.tab != 0) { Nav.back() }
                val top = Nav.stack.lastOrNull()
                when (top) {
                    is Screen.Shorts -> ShortsScreen(top.ids, top.start)
                    else -> Shell(top)
                }
                WatchHost()
                RestoreDialog()
                Nav.addLink?.let { link -> AddDialog(link, Nav.addFolder, Nav.addPreview) { Nav.addLink = null } }
            }
        }
        }
    }
}

@Composable
private fun Shell(top: Screen?) {
    val tabs: List<Pair<String, ImageVector>> = listOf(
        t("الرئيسية", "Home") to Icons.Default.Home,
        t("البحث", "Search") to Icons.Default.Search,
        t("التنزيلات", "Downloads") to Icons.Default.Download,
        t("المكتبة", "Library") to Icons.Default.Folder,
        t("الإعدادات", "Settings") to Icons.Default.Settings
    )
    BoxWithConstraints {
        val wide = maxWidth >= 600.dp
        Scaffold(bottomBar = { if (!wide) BottomBar(tabs, Nav.tab) { Nav.select(it) } }) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    tabs.forEachIndexed { i, (name, icon) ->
                        NavigationRailItem(Nav.tab == i, { Nav.select(i) }, { Icon(icon, name) }, label = { Text(name) })
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val settings by Repo.settings.collectAsState()
                    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val swipeTabs = (settings["tabSwipe"] ?: "1") == "1" && top == null && Nav.tab in 0..3
                    Box(
                        Modifier.weight(1f).fillMaxWidth().pointerInput(swipeTabs, rtl) {
                            if (!swipeTabs) return@pointerInput
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { total = 0f },
                                onDragEnd = { swipeTarget(Nav.tab, total, rtl, 90.dp.toPx())?.let { Nav.select(it) } },
                                onDragCancel = { total = 0f },
                                onHorizontalDrag = { _, dx -> total += dx }
                            )
                        }
                    ) {
                        val motion = LocalMotion.current
                        AnimatedContent(
                            targetState = NavKey(top, Nav.tab),
                            transitionSpec = { navTransition(motion) },
                            label = "nav"
                        ) { key ->
                            when (val screen = key.top) {
                                Screen.Storage -> StorageScreen()
                                Screen.Backups -> BackupScreen()
                                is Screen.Preferences -> SettingsScreen(screen.section)
                                is Screen.Source -> SourceScreen(screen)
                                is Screen.Remote -> RemoteScreen(screen)
                                else -> when (key.tab) {
                                    0 -> HomeScreen()
                                    1 -> SourcesScreen()
                                    2 -> DownloadsScreen()
                                    3 -> LibraryScreen()
                                    else -> MoreScreen()
                                }
                            }
                        }
                    }
                    MiniPlayer()
                }
            }
        }
    }
}

// ---------- عناصر مشتركة ----------

@Composable
fun Header(title: String, back: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
        Text(
            title, Modifier.weight(1f).padding(4.dp), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        actions()
    }
}

@Composable
fun Thumb(source: String, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape((LocalShapeStyle.current.radius * 0.55f).dp)).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        Icon(Icons.Default.Movie, null)
        if (source.isNotEmpty()) AsyncImage(
            model = if (source.startsWith("/")) File(source) else source, contentDescription = null,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop
        )
    }
}

@Composable
fun Empty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.outline)
}

@Composable
fun Menu(items: List<Pair<String, () -> Unit>>, icon: ImageVector = Icons.Default.MoreVert) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(icon, t("خيارات", "Options")) }
        DropdownMenu(open, { open = false }) {
            items.forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }) }
        }
    }
}

@Composable
fun Confirm(message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(t("تأكيد", "Confirm")) } },
        dismissButton = { TextButton(onDismiss) { Text(t("إلغاء", "Cancel")) } }
    )
}

@Composable
fun Input(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, { value = it }, singleLine = true) },
        confirmButton = { TextButton({ if (value.isNotBlank()) { onDismiss(); onOk(value.trim()) } }) { Text(t("حفظ", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(t("إلغاء", "Cancel")) } }
    )
}

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: android.content.ActivityNotFoundException) {
        toast(t("لا يوجد تطبيق لفتح الرابط", "No app can open this link"))
    }
}
