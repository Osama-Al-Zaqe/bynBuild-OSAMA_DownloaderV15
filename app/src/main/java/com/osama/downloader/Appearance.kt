package com.osama.downloader

import android.content.ComponentName
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** قيمة إعداد حالية مع الافتراضي. */
@Composable
private fun setting(name: String, default: String): String {
    val settings by Repo.settings.collectAsState()
    return settings[name] ?: default
}

private fun saveSetting(name: String, value: String) {
    io { Repo.set(name, value) }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(
        title, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary
    )
    Panel(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, name: String, default: Boolean) {
    val on = setting(name, if (default) "1" else "0") == "1"
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { saveSetting(name, if (on) "0" else "1") },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Caption(subtitle)
        }
        Switch(on, { saveSetting(name, if (it) "1" else "0") })
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** أزرار اختيار على شكل أقراص أفقية قابلة للتمرير. */
@Composable
private fun Pills(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            val on = key == current
            Box(
                Modifier.clip(RoundedCornerShape(50)).pressFx(20.dp)
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onPick(key) }.padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text(
                    label, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1
                )
            }
        }
    }
}

/** بلاطة اختيار: محتوى صغير للمعاينة وتحته الاسم، وإطار على المختارة. */
@Composable
private fun Tile(
    label: String, selected: Boolean, enabled: Boolean = true, width: Int = 96,
    onClick: () -> Unit, preview: @Composable () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        Modifier.width(width.dp).clip(RoundedCornerShape(14.dp)).pressFx(14.dp)
            .border(if (selected) 2.dp else 1.dp, if (selected) primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(52.dp).background(Color.Transparent), Alignment.Center) { preview() }
        Text(
            label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = if (!enabled) MaterialTheme.colorScheme.outline else if (selected) primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
private fun TileRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

/** معاينة حية: بطاقة فيديو مصغرة تتغير مع كل اختيار. */
@Composable
private fun LivePreview() {
    Group(t("معاينة", "Preview")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape((LocalShapeStyle.current.radius * 0.55f).dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                Alignment.Center
            ) { Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t("فيديو تجريبي من مكتبتي", "A sample video from my library"), maxLines = 2, style = MaterialTheme.typography.bodyLarge)
                Text(t("قناة تجريبية • 12:30", "Sample channel • 12:30"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text("أبجد هوز ABC 123", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        }
        ActionButton(t("تجربة الزر", "Try the button"), Icons.Default.AutoAwesome, Modifier.fillMaxWidth()) { }
    }
}

/** شاشة المظهر: الألوان والمظاهر الجاهزة والخطوط والأشكال والحركة وسلوك المكتبة. */
@Composable
fun AppearanceSection() {
    val context = LocalContext.current
    val mode = setting("theme", "dark")
    val preset = setting("preset", "navy")
    val accent = setting("accent", "auto")
    val font = setting("font", "default")
    val bold = setting("fontBold", "0")
    val shape = setting("shape", "classic")
    val pulse = setting("pulse", "calm")
    val nav = setting("navMotion", "smooth")
    val animOn = setting("anim", "1") == "1"
    val speed = setting("motionSpeed", "normal")
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    LivePreview()

    Group(t("وضع المظهر", "Theme mode")) {
        Pills(
            listOf("light" to t("فاتح", "Light"), "dark" to t("داكن", "Dark"), "system" to t("تابع للنظام", "Follow system")),
            mode
        ) { saveSetting("theme", it) }
        if (mode != "light") Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("الأسود الكامل (AMOLED)", "Pure black (AMOLED)"), style = MaterialTheme.typography.bodyLarge)
                Caption(t("للمظهر الداكن، يوفر البطارية في شاشات AMOLED", "Dark theme only; saves battery on AMOLED screens"))
            }
            val amoled = setting("amoled", "0") == "1"
            Switch(amoled, { saveSetting("amoled", if (it) "1" else "0") })
        }
    }

    Group(t("المظاهر الجاهزة", "Theme presets")) {
        TileRow {
            Presets.forEach { p ->
                val pal = if (dark) p.dark else p.light
                Tile(if (Repo.get("lang", "ar") == "ar") p.ar else p.en, preset == p.id, onClick = { saveSetting("preset", p.id) }) {
                    Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(pal.bg)).padding(6.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.fillMaxWidth(0.55f).height(6.dp).clip(CircleShape).background(Color(pal.accent)))
                            Box(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(5.dp)).background(Color(pal.card)))
                        }
                    }
                }
            }
        }
    }

    Group(t("لون التمييز", "Accent color")) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val keys = listOf("auto") + Accents.keys
            keys.forEach { key ->
                val color = accentColor(key, presetOf(preset), dark)
                Box(
                    Modifier.size(38.dp).pressFx(19.dp).clip(CircleShape).background(color)
                        .border(if (accent == key) 3.dp else 1.dp, if (accent == key) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clickable { saveSetting("accent", key) },
                    Alignment.Center
                ) {
                    if (accent == key) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = Color.White)
                    else if (key == "auto") Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp), tint = Color.White)
                }
            }
        }
        Caption(t("الدائرة الأولى تتبع لون المظهر الجاهز تلقائيًا", "The first dot follows the preset's own color"))
    }

    Group(t("الخط", "Font")) {
        TileRow {
            FontChoices.forEach { f ->
                val ok = fontAvailable(context, f.id)
                val family = if (f.id == "default") null else fontFamilyFor(context, f.id)
                Tile(
                    (if (Repo.get("lang", "ar") == "ar") f.ar else f.en), font == f.id && ok, ok, 104,
                    onClick = {
                        if (ok) saveSetting("font", f.id)
                        else toast(t("هذا الخط غير مضمّن في هذا البناء من التطبيق", "This font is not included in this build of the app"))
                    }
                ) {
                    Text(
                        "أبجد Aa", fontFamily = family, fontSize = 20.sp, maxLines = 1,
                        color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
        if (FontChoices.any { !fontAvailable(context, it.id) }) Caption(
            t(
                "الخطوط الباهتة غير مضمّنة في هذا البناء. انظر README لإضافتها.",
                "Dimmed fonts are not included in this build. See the README to add them."
            )
        )
        Caption(t("سمك الخط", "Font weight"))
        Pills(listOf("0" to t("عادي", "Regular"), "1" to t("عريض", "Bold")), bold) { saveSetting("fontBold", it) }
        Caption(t("حجم الخط", "Font size"))
        Pills(
            listOf("0.9" to t("صغير", "Small"), "1.0" to t("عادي", "Normal"), "1.15" to t("كبير", "Large"), "1.3" to t("كبير جدًا", "Extra large")),
            setting("fontScale", "1.0")
        ) { saveSetting("fontScale", it) }
    }

    Group(t("شكل الواجهة", "Interface shape")) {
        TileRow {
            ShapeStyles.forEach { st ->
                Tile(if (Repo.get("lang", "ar") == "ar") st.ar else st.en, shape == st.id, onClick = { saveSetting("shape", st.id) }) {
                    val outline = MaterialTheme.colorScheme.outlineVariant
                    Box(
                        Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(st.radius.coerceAtMost(20).dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .then(if (st.bordered) Modifier.border(1.dp, outline, RoundedCornerShape(st.radius.coerceAtMost(20).dp)) else Modifier)
                    )
                }
            }
        }
    }

    Group(t("الحركة", "Motion")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("تفعيل الحركات", "Enable animations"), style = MaterialTheme.typography.bodyLarge)
                Caption(t("إيقافها يجعل كل شيء فوريًا", "Turning it off makes everything instant"))
            }
            Switch(animOn, { saveSetting("anim", if (it) "1" else "0") })
        }
        if (animOn) {
            Caption(t("سرعة الحركة", "Animation speed"))
            Pills(listOf("slow" to t("بطيئة وناعمة", "Slow and smooth"), "normal" to t("عادية", "Normal"), "fast" to t("سريعة", "Fast")), speed) {
                saveSetting("motionSpeed", it)
            }
            Caption(t("نبضة الأزرار والبطاقات", "Button and card pulse"))
            TileRow {
                listOf(
                    "pulse" to t("نابضة", "Bouncy"), "calm" to t("هادئة", "Calm"), "wave" to t("موجة", "Wave"),
                    "glow" to t("توهج", "Glow"), "none" to t("بدون", "None")
                ).forEach { (key, label) ->
                    Tile(label, pulse == key, onClick = { saveSetting("pulse", key) }) {
                        Box(
                            Modifier.size(if (key == "pulse") 34.dp else 40.dp, 26.dp).clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = if (key == "none") 0.35f else 0.9f))
                                .then(if (key == "glow") Modifier.border(3.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(8.dp)) else Modifier)
                        )
                    }
                }
            }
            Caption(t("حركة التنقل بين الشاشات", "Screen transition"))
            TileRow {
                listOf(
                    "smooth" to t("ناعمة", "Smooth"), "slide" to t("انزلاق", "Slide"), "scale" to t("تكبير", "Zoom"),
                    "fade" to t("تلاشي", "Fade"), "instant" to t("فورية", "Instant")
                ).forEach { (key, label) ->
                    Tile(label, nav == key, onClick = { saveSetting("navMotion", key) }) {
                        Box(Modifier.size(40.dp, 30.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
                            Box(
                                Modifier.size(
                                    if (key == "scale") 18.dp else 30.dp, if (key == "scale") 14.dp else 22.dp
                                ).clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = if (key == "fade") 0.45f else 0.9f))
                                    .padding(start = if (key == "slide") 12.dp else 0.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    Group(t("أيقونة التطبيق", "App icon")) {
        AppIconPicker()
    }

    Group(t("أحجام المشغّل والأزرار", "Player and button sizes")) {
        SizePreview()
        val sizes = listOf("small" to t("صغير", "Small"), "normal" to t("عادي", "Normal"), "large" to t("كبير", "Large"), "xl" to t("كبير جدًا", "Extra large"))
        Caption(t("أزرار وأيقونات المشغّل", "Player buttons and icons"))
        Pills(sizes, setting("controlSize", "normal")) { saveSetting("controlSize", it) }
        Caption(t("الشاشات المنبثقة (السرعة، الترجمة…)", "Popups (speed, subtitles…)"))
        Pills(sizes, setting("panelSize", "normal")) { saveSetting("panelSize", it) }
        Caption(t("المشغّل المصغّر أثناء تصفح المكتبة", "Mini player while browsing the library"))
        Pills(sizes, setting("miniSize", "normal")) { saveSetting("miniSize", it) }
        Caption(t("في الفيديو الطولي الصغير تتوقف الأزرار عند أكبر حجم يتسع، وتكبر أكثر في الشاشة الكاملة.", "In a small portrait video the buttons stop at the largest size that fits, and grow more in fullscreen."))
    }

    Group(t("مكان صورة الفيديو", "Video picture position")) {
        Caption(t("في قائمة المكتبة وفي «فيديوهات أخرى» تحت المشغّل", "In the library list and in the \"More videos\" list under the player"))
        Pills(
            listOf("auto" to t("تلقائي", "Auto"), "right" to t("يمين", "Right"), "left" to t("يسار", "Left")),
            setting("thumbSide", "auto")
        ) { saveSetting("thumbSide", it) }
        Caption(t("«تلقائي» يضع الصورة في بداية السطر حسب لغة التطبيق.", "“Auto” puts the picture at the start of the line for the app language."))
    }
}

/** صورة معاينة: غلاف من مكتبتك مع أزرار المشغّل واللوحة المنبثقة والمشغّل المصغّر بالأحجام المختارة. */
@Composable
private fun SizePreview() {
    val control = uiSize(setting("controlSize", "normal"))
    val panel = uiSize(setting("panelSize", "normal"))
    val mini = uiSize(setting("miniSize", "normal"))
    var cover by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        cover = withContext(Dispatchers.IO) { Repo.library.all().firstOrNull { Storage.coverOk(it.thumbnail) }?.thumbnail.orEmpty() }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            val s = playerControlScale(controlScale(minOf(maxWidth.value, maxHeight.value)), setting("controlSize", "normal"), maxHeight.value)
            Thumb(cover, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)))
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size((38 * s).dp).padding(4.dp), tint = Color.White)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.Lock, null, Modifier.size((38 * s).dp).padding(6.dp), tint = Color.White)
                Icon(Icons.Default.Headphones, null, Modifier.size((38 * s).dp).padding(6.dp), tint = Color.White)
                Icon(Icons.Default.ClosedCaption, null, Modifier.size((38 * s).dp).padding(6.dp), tint = Color.White)
                Icon(Icons.Default.MoreVert, null, Modifier.size((38 * s).dp).padding(6.dp), tint = Color.White)
            }
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy((14 * s).dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.SkipPrevious, null, Modifier.size((42 * s).dp).padding(6.dp), tint = Color.White)
                Box(Modifier.size((58 * s).dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), Alignment.Center) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size((40 * s).dp), tint = Color.White)
                }
                Icon(Icons.Default.SkipNext, null, Modifier.size((42 * s).dp).padding(6.dp), tint = Color.White)
            }
            Text("1:23 / 10:00", Modifier.align(Alignment.BottomStart).padding(8.dp), color = Color.White, fontSize = (12 * s).sp)
            // لوحة منبثقة نموذجية بحجمها المختار
            Column(
                Modifier.align(Alignment.CenterEnd).padding(6.dp).width((96 * panel).dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xE61A1E27)).padding((6 * panel).dp),
                verticalArrangement = Arrangement.spacedBy((4 * panel).dp)
            ) {
                Text(t("السرعة", "Speed"), color = Color.White, fontSize = (11 * panel).sp, fontWeight = FontWeight.Bold)
                Text("1.5x", color = Color(0xFF6EA8FF), fontSize = (15 * panel).sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height((3 * panel).dp).clip(CircleShape).background(Color.White.copy(alpha = 0.3f)))
            }
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).height((64 * mini).dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(cover, Modifier.size((113 * mini).dp, (63 * mini).dp))
            Text(t("المشغّل المصغّر", "Mini player"), Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Default.PlayArrow, null, Modifier.size((28 * mini).dp))
            Icon(Icons.Default.Close, null, Modifier.size((28 * mini).dp).padding(end = 4.dp))
        }
    }
}

/** أيقونات التطبيق القابلة للتبديل: كل واحدة activity-alias في المانيفست، واحدة فقط مفعّلة. */
object AppIcon {
    val styles = listOf(
        Triple("default", "IconDefault", R.drawable.icon_preview_default),
        Triple("green", "IconGreen", R.drawable.icon_preview_green),
        Triple("blue", "IconBlue", R.drawable.icon_preview_blue),
        Triple("violet", "IconViolet", R.drawable.icon_preview_violet),
        Triple("sunset", "IconSunset", R.drawable.icon_preview_sunset),
        Triple("neon", "IconNeon", R.drawable.icon_preview_neon),
        Triple("gold", "IconGold", R.drawable.icon_preview_gold),
        Triple("pink", "IconPink", R.drawable.icon_preview_pink),
        Triple("teal", "IconTeal", R.drawable.icon_preview_teal),
        Triple("indigo", "IconIndigo", R.drawable.icon_preview_indigo),
        Triple("graphite", "IconGraphite", R.drawable.icon_preview_graphite)
    )

    private fun component(context: Context, name: String) = ComponentName(context.packageName, "com.osama.downloader.$name")

    /** الأيقونة المفعّلة الآن. */
    fun current(context: Context): String {
        val pm = context.packageManager
        for ((key, name, _) in styles) {
            if (key == "default") continue
            if (pm.getComponentEnabledSetting(component(context, name)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return key
        }
        return "default"
    }

    /** يفعّل الأيقونة المطلوبة أولًا ثم يعطّل الباقي حتى لا يبقى التطبيق بلا أيقونة في أي لحظة. */
    fun apply(context: Context, key: String) {
        val pm = context.packageManager
        val target = styles.firstOrNull { it.first == key } ?: return
        pm.setComponentEnabledSetting(component(context, target.second), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        for ((k, name, _) in styles) {
            if (k != key) pm.setComponentEnabledSetting(component(context, name), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }
}

/** صورة المستخدم من المعرض: تُقصّ مربعة وتُحفظ داخل التطبيق فقط، وتُستعمل كاختصار على الشاشة الرئيسية. */
object CustomIcon {
    private const val SHORTCUT_ID = "osama_custom_icon"
    private const val SIZE = 256

    fun file(context: Context) = java.io.File(context.filesDir, "custom_icon.png")

    fun load(context: Context): android.graphics.Bitmap? =
        file(context).takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }

    /** يقرأ الصورة المختارة، يقصّها مربعة، يدوّر زواياها ويحفظها. يعيد false إن تعذّر فك الصورة. */
    fun import(context: Context, uri: android.net.Uri): Boolean {
        val resolver = context.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, SIZE * 2) }
        val src = resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) } ?: return false
        val (left, top, side) = squareCrop(src.width, src.height).let { Triple(it[0], it[1], it[2]) }
        val out = android.graphics.Bitmap.createBitmap(SIZE, SIZE, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val radius = SIZE * 0.22f
        canvas.drawRoundRect(android.graphics.RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), radius, radius, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, android.graphics.Rect(left, top, left + side, top + side), android.graphics.Rect(0, 0, SIZE, SIZE), paint)
        file(context).outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return true
    }

    fun delete(context: Context) {
        file(context).delete()
        try {
            ShortcutManagerCompat.disableShortcuts(context, listOf(SHORTCUT_ID), t("تمت إزالة الصورة", "Image removed"))
        } catch (_: Exception) {
        }
    }

    /** يطلب من الشاشة الرئيسية إضافة اختصار بصورة المستخدم، أو يحدّث الاختصار الموجود. يعيد رسالة النتيجة. */
    fun pin(context: Context): String {
        val bitmap = load(context) ?: return t("اختر صورة أولًا", "Pick an image first")
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return t("شاشتك الرئيسية لا تدعم إضافة اختصارات من التطبيقات", "Your launcher does not support adding shortcuts from apps")
        }
        val intent = android.content.Intent(context, MainActivity::class.java).setAction(android.content.Intent.ACTION_MAIN)
        val info = ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
            .setShortLabel(context.getString(R.string.app_name))
            .setIcon(IconCompat.createWithBitmap(bitmap))
            .setIntent(intent)
            .build()
        val exists = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).any { it.id == SHORTCUT_ID }
        return if (exists) {
            ShortcutManagerCompat.updateShortcuts(context, listOf(info))
            t("تم تحديث الاختصار الموجود على الشاشة الرئيسية", "The existing home-screen shortcut was updated")
        } else if (ShortcutManagerCompat.requestPinShortcut(context, info, null)) {
            t("وافق على إضافة الاختصار من النافذة التي ظهرت", "Confirm adding the shortcut in the prompt that appeared")
        } else {
            t("تعذّر طلب إضافة الاختصار", "Could not request the shortcut")
        }
    }
}

@Composable
private fun AppIconPicker() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppIcon.current(context)) }
    var pending by remember { mutableStateOf<String?>(null) }
    var customVersion by remember { mutableStateOf(0) }
    val custom = remember(customVersion) { CustomIcon.load(context)?.asImageBitmap() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) io {
            val ok = withContext(Dispatchers.IO) { CustomIcon.import(context, uri) }
            if (ok) customVersion++ else toast(t("تعذر قراءة الصورة", "Could not read the image"))
        }
    }
    val names = mapOf(
        "default" to t("الأصلية", "Original"), "green" to t("خضراء", "Green"), "blue" to t("زرقاء", "Blue"),
        "violet" to t("بنفسجية", "Violet"), "sunset" to t("غروب", "Sunset"), "neon" to t("نيون", "Neon"),
        "gold" to t("ذهبية", "Gold"), "pink" to t("وردية", "Pink"), "teal" to t("فيروزية", "Teal"),
        "indigo" to t("نيلية", "Indigo"), "graphite" to t("رمادية", "Graphite")
    )
    TileRow {
        AppIcon.styles.forEach { (key, _, image) ->
            Tile(names[key].orEmpty(), current == key, onClick = { if (current != key) pending = key }) {
                Image(painterResource(image), null, Modifier.size(52.dp))
            }
        }
        Tile(t("من المعرض", "Gallery"), false, onClick = { picker.launch("image/*") }) {
            if (custom != null) Image(custom, null, Modifier.size(52.dp))
            else Icon(Icons.Default.AddPhotoAlternate, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
        }
    }
    Caption(
        t(
            "تتغير أيقونة التطبيق في شاشة الهاتف الرئيسية وقائمة التطبيقات، وقد يستغرق ظهورها بضع ثوانٍ.",
            "The icon changes on the home screen and in the app list; it may take a few seconds to appear."
        )
    )
    if (custom != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(custom, null, Modifier.size(64.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(t("إضافة صورتي كاختصار على الشاشة الرئيسية", "Add my image as a home-screen shortcut"), Icons.Default.AddPhotoAlternate, Modifier.fillMaxWidth()) {
                    toast(CustomIcon.pin(context))
                }
                ActionButton(t("حذف الصورة", "Remove image"), Icons.Default.Delete, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error) {
                    CustomIcon.delete(context)
                    customVersion++
                }
            }
        }
    }
    Caption(
        t(
            "صورتك لا تستبدل أيقونة التطبيق نفسها (يمنع أندرويد ذلك)؛ تُضاف كاختصار منفصل على الشاشة الرئيسية يفتح التطبيق، وتبقى الصورة داخل التطبيق فقط.",
            "Your image cannot replace the app's own icon (Android does not allow it); it is added as a separate home-screen shortcut that opens the app, and the image stays inside the app only."
        )
    )
    pending?.let { key ->
        Confirm(
            t(
                "تغيير أيقونة التطبيق؟ في بعض الهواتف قد يُغلق التطبيق لحظة التبديل، وقد يختفي اختصاره من الشاشة الرئيسية فتعيد إضافته من قائمة التطبيقات.",
                "Change the app icon? On some phones the app may close while switching, and its home-screen shortcut may disappear; add it again from the app list."
            ),
            { pending = null }
        ) {
            try {
                AppIcon.apply(context, key)
                current = key
                saveSetting("appIcon", key)
            } catch (e: Exception) {
                Repo.log("icon: ${e.message}")
                toast(t("تعذر تغيير الأيقونة", "Could not change the icon"))
            }
        }
    }
}
