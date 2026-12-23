package com.osama.downloader

import android.view.TextureView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun ShortsScreen(ids: List<Long>, start: Int) {
    var videos by remember(ids) { mutableStateOf<List<VideoEntity>?>(null) }
    LaunchedEffect(ids) {
        val found = withContext(Dispatchers.IO) { ids.mapNotNull { Repo.library.byId(it) }.filter { Storage.exists(it.uri) } }
        if (found.isEmpty()) {
            toast(t("الملف مفقود", "File is missing"))
            Nav.back()
        } else videos = found
    }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        val list = videos
        if (list == null) CircularProgressIndicator()
        else ShortsPager(list, list.indexOfFirst { it.id == ids.getOrNull(start) }.coerceAtLeast(0))
    }
}

/** قلّب بالسحب لأعلى ولأسفل، والفيديو يتكرر مثل يوتيوب. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortsPager(videos: List<VideoEntity>, first: Int) {
    val context = LocalContext.current
    val activity = context.activity()
    val pager = rememberPagerState(initialPage = first) { videos.size }
    val favorites by remember { Repo.library.favorites("fav") }.collectAsState(emptyList())
    var paused by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var position by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }
    // موضع السحب أثناء التحكم اليدوي في الشريط (null = لا يسحب)
    var scrub by remember { mutableStateOf<Float?>(null) }
    var commentsOpen by remember { mutableStateOf(false) }
    val commentsOn = Repo.flag("showComments", true)
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Repo.log("shorts player: ${error.errorCodeName}")
                    toast(explainPlayerError(error.errorCodeName, error.message, Repo.get("lang", "ar") == "ar"))
                }
            })
        }
    }
    DisposableEffect(Unit) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                paused = true
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(pager.settledPage) {
        player.setMediaItem(MediaItem.fromUri(videos[pager.settledPage].uri))
        player.prepare()
        player.play()
        paused = false
    }
    LaunchedEffect(Unit) {
        while (true) {
            length = player.duration.takeIf { it > 0 } ?: 0L
            position = player.currentPosition.coerceAtLeast(0L)
            progress = if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
            delay(200)
        }
    }

    // عند فتح التعليقات: ثلاثة أرباع الشاشة للتعليقات والربع الأعلى للفيديو
    Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        VerticalPager(pager, Modifier.fillMaxSize()) { page ->
            val v = videos[page]
            val active = page == pager.settledPage
            val ratio = if (v.width > 0 && v.height > 0) v.width.toFloat() / v.height else 9f / 16f
            val favorite = favorites.any { it.ref == v.uri }
            Box(
                Modifier.fillMaxSize().clickable {
                    if (active) {
                        paused = !paused
                        if (paused) player.pause() else player.play()
                    }
                },
                Alignment.Center
            ) {
                if (active) AndroidView(
                    factory = { TextureView(it).also { view -> player.setVideoTextureView(view) } },
                    modifier = Modifier.aspectRatio(ratio),
                    onRelease = { player.clearVideoTextureView(it) }
                ) else Thumb(v.thumbnail, Modifier.aspectRatio(ratio))
                if (active && paused) Icon(Icons.Default.PlayArrow, null, Modifier.size(80.dp), tint = Color.White.copy(alpha = 0.85f))

                // اسم الفيديو وصورة القناة في الأسفل (ومعها شريط التحكم الكبير عند الإيقاف)
                if (!commentsOpen) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f))) {
                if (active && paused && length > 0) ScrubPanel(
                    scrub ?: progress, length,
                    { scrub = it },
                    {
                        scrub?.let { player.seekTo((it * length).toLong()) }
                        scrub = null
                    }
                )
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(14.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (v.channel.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            ChannelAvatar(v.channel, 40)
                            Text(v.channel, Modifier.padding(horizontal = 8.dp), color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Text(v.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (commentsOn) IconButton({ commentsOpen = true }) {
                        Icon(Icons.Default.Comment, t("التعليقات", "Comments"), tint = Color(0xFF5BD6A0))
                    }
                    IconButton({ io { Repo.toggleFavorite(v.uri, "fav", v.title, v.channel, v.thumbnail) } }) {
                        Icon(
                            if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, t("المفضلة", "Favorite"),
                            tint = if (favorite) Color(0xFFFF4D67) else Color.White
                        )
                    }
                }
                }
            }
        }
        Row(Modifier.statusBarsPadding().fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back"), tint = Color.White) }
            Text("Shorts", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (!paused && !commentsOpen) LinearProgressIndicator(
            progress = { progress }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(),
            color = Color(0xFFFF4D67), trackColor = Color.Transparent
        )
    }
    if (commentsOpen) ShortsCommentsPanel(
        videos[pager.settledPage], { commentsOpen = false }, Modifier.fillMaxHeight(0.75f)
    )
    }
}

/** شريط تقدم كبير يظهر عند إيقاف الشورت: اسحب للتنقل، وتحته الزمن الحالي والمدة الكلية. */
@Composable
private fun ScrubPanel(fraction: Float, lengthMs: Long, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val shownMs = (fraction * lengthMs).toLong()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Slider(
                value = fraction.coerceIn(0f, 1f), onValueChange = onChange, onValueChangeFinished = onDone,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFFF4D67), activeTrackColor = Color(0xFFFF4D67),
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                ),
                modifier = Modifier.fillMaxWidth().height(40.dp)
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${fmtTime(shownMs / 1000)}  (${shownMs / 1000} ${t("ث", "s")})",
                    color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold
                )
                Text(
                    "${fmtTime(lengthMs / 1000)}  (${lengthMs / 1000} ${t("ث", "s")})",
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
