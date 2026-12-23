package com.osama.downloader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// ألوان التصميم: كحلي داكن مع أزرق وسماوي وأخضر
val DarkColors = darkColorScheme(
    primary = Color(0xFF2B66FF), onPrimary = Color.White,
    primaryContainer = Color(0xFF152B5E), onPrimaryContainer = Color(0xFFD8E4FF),
    secondary = Color(0xFF07B2D6), onSecondary = Color.White,
    secondaryContainer = Color(0xFF0C3243), onSecondaryContainer = Color(0xFFC2EEFA),
    tertiary = Color(0xFF10B981), onTertiary = Color.White,
    background = Color(0xFF070E1C), onBackground = Color(0xFFEDF2FC),
    surface = Color(0xFF070E1C), onSurface = Color(0xFFEDF2FC),
    surfaceVariant = Color(0xFF16233B), onSurfaceVariant = Color(0xFF93A1BA),
    surfaceContainerLowest = Color(0xFF060C18), surfaceContainerLow = Color(0xFF0B1425),
    surfaceContainer = Color(0xFF0F1A2E), surfaceContainerHigh = Color(0xFF132037),
    surfaceContainerHighest = Color(0xFF18263F),
    outline = Color(0xFF6F7F9C), outlineVariant = Color(0xFF1F2C47), error = Color(0xFFFF6B6B)
)
val LightColors = lightColorScheme(
    primary = Color(0xFF2159EB), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Color(0xFF0B2566),
    secondary = Color(0xFF0787A8), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3F1F8), onSecondaryContainer = Color(0xFF063A48),
    tertiary = Color(0xFF05875C), onTertiary = Color.White,
    background = Color(0xFFF2F5FB), onBackground = Color(0xFF0D1730),
    surface = Color(0xFFF2F5FB), onSurface = Color(0xFF0D1730),
    surfaceVariant = Color(0xFFE5EBF6), onSurfaceVariant = Color(0xFF56627A),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFF),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEDF1F9),
    outline = Color(0xFF7A869E), outlineVariant = Color(0xFFD7DFEE)
)

val Violet = Color(0xFF8B6CF6)
val Amber = Color(0xFFF5A524)

/** بطاقة بزوايا دائرية وحد رفيع. */
@Composable
fun Panel(
    modifier: Modifier = Modifier, border: Color = MaterialTheme.colorScheme.outlineVariant,
    onClick: (() -> Unit)? = null, padding: Int = 14, content: @Composable ColumnScope.() -> Unit
) {
    val look = LocalShapeStyle.current
    val shape = RoundedCornerShape(look.radius.dp)
    var m = modifier
    if (onClick != null) m = m.pressFx(look.radius.dp)
    m = m.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
    if (look.bordered) m = m.border(1.dp, border, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding((padding * look.pad).dp), content = content)
}

@Composable
fun ActionButton(
    text: String, icon: ImageVector, modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, onClick: () -> Unit
) {
    Button(
        onClick, modifier.pressFx(14.dp).heightIn(min = 52.dp), enabled = enabled, shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Icon(icon, null, Modifier.size(20.dp))
    }
}

/** حقل إدخال بنفس شكل التصميم: زر مسح في البداية وأيقونة في النهاية. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, icon: ImageVector,
    modifier: Modifier = Modifier, lines: Int = 1, onSearch: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value, onChange, modifier,
        singleLine = lines == 1, maxLines = lines,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, textDirection = TextDirection.Content),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Default),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
        decorationBox = { inner ->
            Row(
                Modifier.clip(shape).background(colors.surfaceContainerLow).border(1.dp, colors.outlineVariant, shape)
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (value.isNotEmpty()) Icon(
                    Icons.Default.Close, t("مسح", "Clear"),
                    Modifier.clip(CircleShape).clickable { onChange("") }.padding(4.dp).size(18.dp), tint = colors.onSurfaceVariant
                )
                Box(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)) {
                    if (value.isEmpty()) Text(
                        hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    inner()
                }
                Icon(icon, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
            }
        }
    )
}

/** قائمة منسدلة. */
@Composable
fun <T> Select(
    label: String, options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerLow).border(1.dp, colors.outlineVariant, shape)
                .clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(
                    options.firstOrNull { it.first == selected }?.second.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Default.ArrowDropDown, null, tint = colors.secondary)
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    { Text(text) }, { open = false; onSelect(value) },
                    trailingIcon = { if (value == selected) Icon(Icons.Default.Check, null, tint = colors.secondary) }
                )
            }
        }
    }
}

@Composable
fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                value == selected, { onSelect(value) }, { Text(label) }, shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = Color.White
                )
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun RecentSearches(onPick: (String) -> Unit) {
    val settings by Repo.settings.collectAsState()
    val list = Recents.searches(settings)
    if (list.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Schedule, null, Modifier.size(18.dp), tint = colors.primary)
            Spacer(Modifier.width(6.dp))
            Text(t("عمليات البحث الأخيرة", "Recent searches"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(
                t("مسح الكل", "Clear all"), Modifier.clickable { Recents.clearSearches() }.padding(6.dp),
                color = colors.secondary, style = MaterialTheme.typography.labelLarge
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { word ->
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.clip(shape).background(colors.surfaceVariant).border(BorderStroke(1.dp, colors.outlineVariant), shape),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        word, Modifier.clickable { onPick(word) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1
                    )
                    Icon(
                        Icons.Default.Close, t("إزالة", "Remove"),
                        Modifier.clickable { Recents.removeSearch(word) }.padding(8.dp).size(14.dp), tint = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** صورة مصغرة مع مدة الفيديو. */
@Composable
fun DurationThumb(source: String, seconds: Long, modifier: Modifier, badge: String = "") {
    Box(modifier) {
        Thumb(source, Modifier.matchParentSize())
        val text = if (seconds > 0) fmtTime(seconds) else badge
        if (text.isNotEmpty()) Text(
            text,
            Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 6.dp, vertical = 1.dp),
            color = Color.White, style = MaterialTheme.typography.labelSmall
        )
    }
}

/** شريط التنقل السفلي؛ ترتيبه ثابت كما في التصميم (الرئيسية على اليسار). */
@Composable
fun BottomBar(items: List<Pair<String, ImageVector>>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow)) {
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.navigationBarsPadding()) {
                items.forEachIndexed { i, (name, icon) ->
                    val color = if (i == selected) colors.primary else colors.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).selectable(i == selected, role = Role.Tab) { onSelect(i) }.padding(top = 10.dp, bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(icon, null, tint = color)
                        Text(name, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        Box(
                            Modifier.padding(top = 4.dp).size(width = 40.dp, height = 3.dp).clip(CircleShape)
                                .background(if (i == selected) colors.primary else Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}
