package com.osama.downloader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** سرعات جاهزة تظهر كأزرار صغيرة تحت شريط السرعة. */
val SpeedPresets = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)

fun speedLabel(speed: Float): String {
    val v = clampSpeed(speed)
    return (if (v == v.toInt().toFloat()) "${v.toInt()}" else "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')) + "x"
}

/**
 * لوحة جانبية صغيرة فوق الفيديو (مثل يوتيوب): تظهر على جانب الشاشة ولا تحجب الفيديو ولا تعتّمه.
 * الضغط خارجها يغلقها. تُوضع داخل صندوق الفيديو.
 */
@Composable
fun SidePanel(title: String, areaWidth: Dp, areaHeight: Dp, onClose: () -> Unit, content: @Composable () -> Unit) {
    val direction = LocalLayoutDirection.current
    val motion = LocalMotion.current
    var shown by remember { mutableStateOf(!motion.enabled) }
    LaunchedEffect(Unit) { shown = true }
    val k = uiSize(Repo.get("panelSize", "normal"))
    val base = LocalDensity.current
    val width = (areaWidth * 0.6f * k).coerceAtLeast(210.dp * k).coerceAtMost(300.dp * k).coerceAtMost(areaWidth - 12.dp)
    // اللوحة دائمًا على يمين الشاشة، ومحتواها يتبع اتجاه اللغة
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
        ) {
            AnimatedVisibility(
                shown, Modifier.align(Alignment.CenterEnd),
                enter = if (motion.enabled) slideInHorizontally(tween(motion.ms(220), easing = FastOutSlowInEasing)) { it / 2 } +
                    fadeIn(tween(motion.ms(200))) else EnterTransition.None,
                exit = ExitTransition.None
            ) {
                // لا يستهلك الضغط داخل اللوحة حتى لا تُغلق
                Column(
                    Modifier.padding(6.dp).width(width).heightIn(max = (areaHeight - 12.dp).coerceAtLeast(120.dp))
                        .clip(RoundedCornerShape(16.dp)).background(Color(0xE61A1E27))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                ) {
                    // حجم اللوحة: نضرب الكثافة فتكبر الأزرار والنصوص معًا
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(base.density * k, base.fontScale)) {
                        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                title, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClose), Alignment.Center) {
                                Icon(Icons.Default.Close, t("إغلاق", "Close"), Modifier.size(18.dp), tint = Color.White)
                            }
                        }
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

/** خيار واحد داخل اللوحة الجانبية، مع علامة على الخيار الحالي. */
@Composable
fun PanelOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = Color(0xFF6EA8FF)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(20.dp), Alignment.Center) {
            if (selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = accent)
        }
        Text(
            label, Modifier.padding(start = 8.dp), color = if (selected) accent else Color.White, fontSize = 14.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

/** زر صغير مستدير الزوايا (سرعة جاهزة، زيادة، نقصان). */
@Composable
fun MiniChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color(0xFF6EA8FF) else Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 7.dp),
        Alignment.Center
    ) {
        Text(label, color = if (selected) Color.Black else Color.White, fontSize = 12.sp, maxLines = 1)
    }
}

/** شريط السرعة من 0.1x إلى 4x مع أزرار جاهزة وضبط دقيق ±0.05. */
@Composable
fun SpeedPanelBody(speed: Float, onChange: (Float) -> Unit) {
    val accent = Color(0xFF6EA8FF)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        MiniChip("−", false, Modifier.width(44.dp)) { onChange(clampSpeed(speed - 0.05f)) }
        Text(speedLabel(speed), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        MiniChip("+", false, Modifier.width(44.dp)) { onChange(clampSpeed(speed + 0.05f)) }
    }
    Slider(
        value = speed, onValueChange = { onChange(clampSpeed(it)) }, valueRange = 0.1f..4f,
        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Color.White.copy(alpha = 0.25f))
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0.1x", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
        Text("4x", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
    }
    SpeedPresets.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { preset ->
                MiniChip(speedLabel(preset), clampSpeed(speed) == preset, Modifier.weight(1f)) { onChange(preset) }
            }
        }
    }
}

/** شريط مستوى الصوت داخل اللوحة الجانبية. */
@Composable
fun VolumePanelBody(volume: Float, onChange: (Float) -> Unit) {
    val accent = Color(0xFF6EA8FF)
    Text("${(volume * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.fillMaxWidth())
    Slider(
        value = volume, onValueChange = onChange,
        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Color.White.copy(alpha = 0.25f))
    )
}
