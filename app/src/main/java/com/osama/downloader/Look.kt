package com.osama.downloader

import android.content.Context
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import android.os.SystemClock
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** لوحة ألوان كاملة لمظهر واحد بنسختيه الداكنة والفاتحة. */
class Palette(
    val bg: Long, val card: Long, val high: Long, val variant: Long,
    val text: Long, val muted: Long, val line: Long, val accent: Long
)

class Preset(val id: String, val ar: String, val en: String, val dark: Palette, val light: Palette)

/** المظاهر الجاهزة. «كحلي» هو المظهر الأصلي للتطبيق ويبقى الافتراضي. */
val Presets = listOf(
    Preset(
        "navy", "كحلي", "Navy",
        Palette(0xFF070E1C, 0xFF0F1A2E, 0xFF132037, 0xFF16233B, 0xFFEDF2FC, 0xFF93A1BA, 0xFF1F2C47, 0xFF2B66FF),
        Palette(0xFFF2F5FB, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFE5EBF6, 0xFF0D1730, 0xFF56627A, 0xFFD7DFEE, 0xFF2159EB)
    ),
    Preset(
        "calm", "هادئ", "Calm",
        Palette(0xFF10161A, 0xFF182126, 0xFF1E2A30, 0xFF223038, 0xFFE6EEF0, 0xFF8FA3A8, 0xFF2B3C43, 0xFF3FB8A0),
        Palette(0xFFF1F6F5, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFE0ECEA, 0xFF10201F, 0xFF54706C, 0xFFCBDCD9, 0xFF1F9A84)
    ),
    Preset(
        "royal", "ملكي", "Royal",
        Palette(0xFF140F22, 0xFF1D1632, 0xFF251C40, 0xFF2D2350, 0xFFF0EAFF, 0xFFA79BC9, 0xFF3A2F5E, 0xFF9B7BFF),
        Palette(0xFFF6F2FF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFEAE3FA, 0xFF1B1233, 0xFF625580, 0xFFD9CFF0, 0xFF6B45E0)
    ),
    Preset(
        "midnight", "منتصف الليل", "Midnight",
        Palette(0xFF03060F, 0xFF0A1022, 0xFF101830, 0xFF16213D, 0xFFE8EEFF, 0xFF8393B8, 0xFF1B2646, 0xFF5B8CFF),
        Palette(0xFFEFF2FA, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFE1E7F5, 0xFF0A1226, 0xFF55627F, 0xFFD0D8EC, 0xFF2F5FE0)
    ),
    Preset(
        "ocean", "محيط", "Ocean",
        Palette(0xFF061519, 0xFF0C2229, 0xFF112C35, 0xFF16363F, 0xFFE3F5F8, 0xFF86AEB8, 0xFF1D424D, 0xFF14B8D6),
        Palette(0xFFEEF8FA, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFDCEEF2, 0xFF08242B, 0xFF4C7480, 0xFFC4E0E6, 0xFF0A8FA8)
    ),
    Preset(
        "paper", "ورقي دافئ", "Warm paper",
        Palette(0xFF1C1814, 0xFF262019, 0xFF2E271F, 0xFF372F25, 0xFFF3EADB, 0xFFB3A48C, 0xFF433A2D, 0xFFE0A24A),
        Palette(0xFFF7F0E3, 0xFFFFFBF2, 0xFFFFFBF2, 0xFFEBE1CE, 0xFF2B2216, 0xFF7D6E55, 0xFFDDD0B8, 0xFFB86E1D)
    )
)

fun presetOf(id: String?): Preset = Presets.firstOrNull { it.id == id } ?: Presets[0]

/** ألوان التمييز العشرة: الاسم -> (للداكن، للفاتح). «auto» يعني لون المظهر نفسه. */
val Accents = linkedMapOf(
    "blue" to (0xFF2B66FF to 0xFF2159EB),
    "violet" to (0xFF8B6CF6 to 0xFF6D4AE0),
    "green" to (0xFF10B981 to 0xFF05875C),
    "orange" to (0xFFF59E0B to 0xFFC77700),
    "pink" to (0xFFEC4899 to 0xFFC72A78),
    "teal" to (0xFF14B8A6 to 0xFF0D8A7C),
    "red" to (0xFFEF4444 to 0xFFC62828),
    "gold" to (0xFFEAB308 to 0xFFA67C00),
    "indigo" to (0xFF6366F1 to 0xFF4338CA),
    "cyan" to (0xFF06B6D4 to 0xFF0891B2)
)

fun accentColor(key: String, preset: Preset, dark: Boolean): Color {
    val own = Accents[key]
    return Color(if (own != null) (if (dark) own.first else own.second) else (if (dark) preset.dark.accent else preset.light.accent))
}

/** يركّب نظام الألوان من المظهر الجاهز واللون المختار والوضع الأسود الكامل. */
fun appColors(dark: Boolean, presetId: String, accentKey: String, amoled: Boolean): ColorScheme {
    val preset = presetOf(presetId)
    val p = if (dark) preset.dark else preset.light
    val main = accentColor(accentKey, preset, dark)
    val bg = Color(p.bg)
    val card = Color(p.card)
    val container = if (dark) main.copy(alpha = 0.25f).compositeOver(bg) else main.copy(alpha = 0.16f).compositeOver(Color.White)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    var c = base.copy(
        primary = main, onPrimary = Color.White,
        primaryContainer = container, onPrimaryContainer = if (dark) Color.White else main,
        secondary = if (dark) Color(0xFF07B2D6) else Color(0xFF0787A8), onSecondary = Color.White,
        secondaryContainer = if (dark) Color(0xFF0C3243) else Color(0xFFD3F1F8),
        onSecondaryContainer = if (dark) Color(0xFFC2EEFA) else Color(0xFF063A48),
        tertiary = if (dark) Color(0xFF10B981) else Color(0xFF05875C), onTertiary = Color.White,
        background = bg, onBackground = Color(p.text), surface = bg, onSurface = Color(p.text),
        surfaceVariant = Color(p.variant), onSurfaceVariant = Color(p.muted),
        surfaceContainerLowest = if (dark) bg else Color.White,
        surfaceContainerLow = if (dark) Color(p.card).copy(alpha = 0.6f).compositeOver(bg) else Color(p.card).copy(alpha = 0.7f).compositeOver(bg),
        surfaceContainer = card, surfaceContainerHigh = Color(p.high),
        surfaceContainerHighest = if (dark) Color(p.variant) else Color(p.variant).copy(alpha = 0.6f).compositeOver(Color.White),
        outline = Color(p.muted).copy(alpha = 0.8f).compositeOver(bg), outlineVariant = Color(p.line),
        error = if (dark) Color(0xFFFF6B6B) else Color(0xFFBA1A1A)
    )
    if (dark && amoled) c = c.copy(
        background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF070707), surfaceContainer = Color(0xFF0E0E0E),
        surfaceContainerHigh = Color(0xFF141414), surfaceContainerHighest = Color(0xFF1A1A1A),
        surfaceVariant = Color(0xFF181818), outlineVariant = Color(0xFF262626)
    )
    return c
}

// ---------- الخطوط ----------

class FontChoice(val id: String, val ar: String, val en: String, val files: List<Pair<String, Int>>)

/**
 * الخطوط الاختيارية: تُقرأ من ملفات res/font إن وُجدت في البناء (almarai، cairo…).
 * الخط الأصلي هو خط النظام ويعمل دائمًا. الخط غير المضمّن لا يمكن اختياره.
 */
val FontChoices = listOf(
    FontChoice("default", "الأصلي", "System", emptyList()),
    FontChoice("almarai", "المراعي", "Almarai", listOf("almarai" to 400, "almarai_bold" to 700)),
    FontChoice("alexandria", "الإسكندرية", "Alexandria", listOf("alexandria" to 400)),
    FontChoice("readex", "ريدكس", "Readex", listOf("readex" to 400)),
    FontChoice("cairo", "كايرو", "Cairo", listOf("cairo" to 400)),
    FontChoice("tajawal", "تجوال", "Tajawal", listOf("tajawal" to 400, "tajawal_bold" to 700))
)

/** عائلة الخط من ملفات التطبيق، أو null إذا لم يكن الخط مضمّنًا في هذا البناء. */
fun fontFamilyFor(context: Context, id: String): FontFamily? {
    val choice = FontChoices.firstOrNull { it.id == id } ?: return null
    if (choice.files.isEmpty()) return null
    val found = choice.files.map { (name, weight) -> weight to context.resources.getIdentifier(name, "font", context.packageName) }
        .filter { it.second != 0 }
    if (found.isEmpty()) return null
    val fonts = found.map { (weight, res) -> Font(res, if (weight >= 600) FontWeight.Bold else FontWeight.Normal) }
    // خط بملف واحد (متغيّر): الوزن العريض يُستخرج من نفس الملف
    return FontFamily(if (fonts.size == 1) fonts + Font(found[0].second, FontWeight.Bold) else fonts)
}

fun fontAvailable(context: Context, id: String): Boolean = id == "default" || fontFamilyFor(context, id) != null

private fun TextStyle.restyle(family: FontFamily?, bold: Boolean): TextStyle {
    var s = if (family != null) copy(fontFamily = family) else this
    if (bold) {
        val w = s.fontWeight?.weight ?: 400
        s = s.copy(fontWeight = FontWeight(maxOf(w, 600)))
    }
    return s
}

fun appTypography(family: FontFamily?, bold: Boolean): Typography {
    val d = Typography()
    return Typography(
        displayLarge = d.displayLarge.restyle(family, bold), displayMedium = d.displayMedium.restyle(family, bold),
        displaySmall = d.displaySmall.restyle(family, bold), headlineLarge = d.headlineLarge.restyle(family, bold),
        headlineMedium = d.headlineMedium.restyle(family, bold), headlineSmall = d.headlineSmall.restyle(family, bold),
        titleLarge = d.titleLarge.restyle(family, bold), titleMedium = d.titleMedium.restyle(family, bold),
        titleSmall = d.titleSmall.restyle(family, bold), bodyLarge = d.bodyLarge.restyle(family, bold),
        bodyMedium = d.bodyMedium.restyle(family, bold), bodySmall = d.bodySmall.restyle(family, bold),
        labelLarge = d.labelLarge.restyle(family, bold), labelMedium = d.labelMedium.restyle(family, bold),
        labelSmall = d.labelSmall.restyle(family, bold)
    )
}

// ---------- الأشكال ----------

/** شكل الواجهة: نصف قطر البطاقات، وهل لها حد، ومقياس الحشوة. */
class ShapeStyle(val id: String, val ar: String, val en: String, val radius: Int, val bordered: Boolean, val pad: Float)

val ShapeStyles = listOf(
    ShapeStyle("classic", "كلاسيك", "Classic", 18, true, 1f),
    ShapeStyle("flat", "مسطح", "Flat", 10, false, 1f),
    ShapeStyle("compact", "مضغوط", "Compact", 12, true, 0.72f),
    ShapeStyle("square", "مربع", "Square", 3, true, 1f),
    ShapeStyle("soft", "ناعم", "Soft", 28, true, 1.1f)
)

fun shapeStyleOf(id: String?): ShapeStyle = ShapeStyles.firstOrNull { it.id == id } ?: ShapeStyles[0]

fun appShapes(style: ShapeStyle): Shapes {
    val r = style.radius.toFloat()
    fun s(f: Float) = RoundedCornerShape((r * f).dp)
    return Shapes(extraSmall = s(0.25f), small = s(0.5f), medium = s(0.75f), large = s(1f), extraLarge = s(1.4f))
}

val LocalShapeStyle = compositionLocalOf { ShapeStyles[0] }

// ---------- الحركة ----------

/** إعدادات الحركة: تفعيلها، سرعتها، نبضة الأزرار، وحركة التنقل. */
class Motion(val enabled: Boolean, val factor: Float, val pulse: String, val nav: String) {
    /** مدة بالمللي ثانية بعد تطبيق السرعة؛ صفر عند إيقاف الحركة. */
    fun ms(base: Int): Int = if (!enabled) 0 else (base * factor).toInt().coerceAtLeast(1)
}

val LocalMotion = compositionLocalOf { Motion(true, 1f, "calm", "smooth") }

fun motionOf(settings: Map<String, String>): Motion {
    val on = (settings["anim"] ?: "1") == "1"
    val factor = when (settings["motionSpeed"]) {
        "slow" -> 1.6f
        "fast" -> 0.65f
        else -> 1f
    }
    return Motion(on, factor, settings["pulse"] ?: "calm", settings["navMotion"] ?: "smooth")
}

/** زمن الحركة الحالي (يُستعمل في التحريك العام). */
@Composable
fun motionMs(base: Int): Int = LocalMotion.current.ms(base)

/**
 * تأثير اللمس: تصغير نابض أو هادئ أو موجة أو توهج حسب إعداد «نبضة الأزرار».
 * يراقب اللمس دون استهلاكه، ويتوقف إذا تحرك الإصبع (تمرير القائمة) حتى لا تبقى البطاقة صغيرة أثناء التمرير.
 */
@Composable
fun Modifier.pressFx(radius: Dp = 18.dp): Modifier {
    val motion = LocalMotion.current
    val style = motion.pulse
    if (!motion.enabled || style == "none") return this
    var pressed by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var wave by remember { mutableIntStateOf(0) }
    val target = if (pressed) when (style) {
        "pulse" -> 0.9f
        "wave" -> 0.97f
        "glow" -> 1.02f
        else -> 0.96f
    } else 1f
    val scale by animateFloatAsState(
        target,
        if (style == "pulse") spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        else tween(motion.ms(140), easing = FastOutSlowInEasing),
        label = "press"
    )
    val glow by animateFloatAsState(if (pressed && style == "glow") 1f else 0f, tween(motion.ms(200)), label = "glow")
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(wave) {
        if (wave > 0) {
            ripple.snapTo(0f)
            ripple.animateTo(1f, tween(motion.ms(450), easing = FastOutSlowInEasing))
        }
    }
    val color = MaterialTheme.colorScheme.primary
    return this
        .pointerInput(style) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                origin = down.position
                pressed = true
                if (style == "wave") wave++
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                pressed = false
            }
        }
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .drawBehind {
            if (style == "glow" && glow > 0.01f) {
                drawRoundRect(
                    color.copy(alpha = 0.7f * glow), cornerRadius = CornerRadius(radius.toPx()),
                    style = Stroke(width = 3.dp.toPx())
                )
            }
            if (style == "wave" && ripple.value < 1f) {
                val reach = maxOf(size.width, size.height)
                drawCircle(color.copy(alpha = 0.22f * (1f - ripple.value)), radius = reach * ripple.value, center = origin)
            }
        }
}

/** مفتاح الشاشة الحالية في التنقل: شاشة فرعية أو تبويب. */
data class NavKey(val top: Screen?, val tab: Int)

private fun navForward(a: NavKey, b: NavKey) = when {
    a.top == null && b.top != null -> true
    a.top != null && b.top == null -> false
    a.top == null && b.top == null -> b.tab >= a.tab
    else -> true
}

/** حركة الانتقال بين الشاشات حسب إعداد «حركة التنقل». */
fun AnimatedContentTransitionScope<NavKey>.navTransition(m: Motion): ContentTransform {
    if (!m.enabled || m.nav == "instant") return EnterTransition.None togetherWith ExitTransition.None
    val ms = m.ms(320)
    return when (m.nav) {
        "slide" -> {
            val dir = if (navForward(initialState, targetState)) AnimatedContentTransitionScope.SlideDirection.Start
            else AnimatedContentTransitionScope.SlideDirection.End
            slideIntoContainer(dir, tween(ms, easing = FastOutSlowInEasing)) togetherWith
                slideOutOfContainer(dir, tween(ms, easing = FastOutSlowInEasing))
        }
        "scale" -> (scaleIn(tween(ms, easing = FastOutSlowInEasing), initialScale = 0.92f) + fadeIn(tween(ms))) togetherWith
            fadeOut(tween(ms / 2))
        "fade" -> fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
        else -> (fadeIn(tween(ms)) + slideInVertically(tween(ms, easing = FastOutSlowInEasing)) { it / 24 }) togetherWith
            fadeOut(tween(ms / 2))
    }
}

/** حماية الفتح العرضي: تتجاهل الضغط أثناء تمرير القوائم وبعده مباشرة (يوقف الإصبع التمرير فلا يفتح فيديو). */
object TapGuard {
    private val active = HashSet<Any>()
    private var endedAt = 0L

    fun update(key: Any, scrolling: Boolean) {
        if (scrolling) active.add(key)
        else if (active.remove(key)) endedAt = SystemClock.uptimeMillis()
    }

    fun ok(): Boolean =
        tapAllowed(active.isNotEmpty(), SystemClock.uptimeMillis() - endedAt, tapGuardMs(Repo.get("tapGuard", "normal")))
}

/** يربط قائمة قابلة للتمرير بحماية اللمس. */
@Composable
fun TapGuardOn(state: ScrollableState) {
    LaunchedEffect(state) {
        try {
            snapshotFlow { state.isScrollInProgress }.collect { TapGuard.update(state, it) }
        } finally {
            TapGuard.update(state, false)
        }
    }
}
