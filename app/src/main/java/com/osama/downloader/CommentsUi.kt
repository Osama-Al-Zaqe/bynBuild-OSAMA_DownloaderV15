package com.osama.downloader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** لون ثابت لكل اسم، فيعرف القارئ الشخص نفسه بسهولة. */
fun avatarColor(name: String): Color = Color.hsv((Math.abs(name.hashCode()) % 360).toFloat(), 0.5f, 0.72f)

/**
 * قائمة التعليقات: دائرة بأول حرف من الاسم، والاسم والتاريخ بجانبها، والتعليق تحتها.
 * تُستخدم في صفحة التعليقات الكاملة وفي لوحة الشورتس.
 */
@Composable
fun CommentsFeed(video: VideoEntity, dark: Boolean, modifier: Modifier = Modifier) {
    val items by produceState<List<CommentItem>?>(null, video.id) { value = withContext(Dispatchers.IO) { Comments.load(video) } }
    val text = if (dark) Color.White else MaterialTheme.colorScheme.onSurface
    val dim = if (dark) Color.White.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
    val list = items
    when {
        list == null -> Box(modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Text(t("جارٍ التحميل…", "Loading…"), color = dim) }
        list.isEmpty() -> Box(modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
            Text(
                t(
                    "لا توجد تعليقات محفوظة مع هذا الفيديو. فعّل «حفظ التعليقات» من خيارات التنزيل قبل تنزيل الفيديو.",
                    "No comments saved with this video. Turn on “Save comments” in the download options before downloading."
                ),
                color = dim, fontSize = 14.sp
            )
        }
        else -> LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            items(list) { c ->
                Row(Modifier.fillMaxWidth().padding(start = if (c.reply) 36.dp else 0.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.size(if (c.reply) 28.dp else 36.dp).clip(CircleShape).background(avatarColor(c.author)),
                        Alignment.Center
                    ) { Text(avatarLetter(c.author), color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (c.reply) 13.sp else 16.sp) }
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.author.ifEmpty { "—" }, color = text, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f, false))
                            if (c.time > 0) Text("  " + fmtDate(c.time), color = dim, fontSize = 12.sp)
                        }
                        Text(c.text, color = text, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
                        if (c.likes > 0) Text("👍 " + shortCount(c.likes), color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

/** صفحة التعليقات الكاملة (نافذة بملء الشاشة) لفيديو المكتبة. */
@Composable
fun CommentsPage(video: VideoEntity, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
                    Column(Modifier.weight(1f)) {
                        Text(t("التعليقات", "Comments") + if (video.commentCount > 0) " (" + shortCount(video.commentCount) + ")" else "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(video.title, maxLines = 1, color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
                    }
                }
                HorizontalDivider()
                CommentsFeed(video, dark = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** لوحة تعليقات الشورتس: تأخذ ثلاثة أرباع الشاشة ويبقى الربع الأعلى للفيديو. */
@Composable
fun ShortsCommentsPanel(video: VideoEntity, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(Color(0xFF14171D))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("التعليقات", "Comments") + if (video.commentCount > 0) " (" + shortCount(video.commentCount) + ")" else "",
                Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp
            )
            IconButton(onClose) { Icon(Icons.Default.Close, t("إغلاق", "Close"), tint = Color.White) }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
        CommentsFeed(video, dark = true, modifier = Modifier.weight(1f).navigationBarsPadding())
    }
}
