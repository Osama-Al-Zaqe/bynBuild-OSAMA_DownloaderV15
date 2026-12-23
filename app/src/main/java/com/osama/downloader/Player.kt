package com.osama.downloader

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** PlayerView بسطح TextureView (من ملف التخطيط)، حتى لا يختفي الفيديو عند سحب الصفحة أو تلاشيها. */
private fun texturePlayerView(ctx: android.content.Context): PlayerView =
    android.view.LayoutInflater.from(ctx).inflate(R.layout.player_texture, null, false) as PlayerView

private var lastHintAt = 0L

/** تلميح قصير لا يتكرر أكثر من مرة كل ثانيتين، حتى لا تتراكم الرسائل. */
private fun hintOnce(text: String) {
    val now = System.currentTimeMillis()
    if (now - lastHintAt > 2000) {
        lastHintAt = now
        toast(text)
    }
}

private class Ready(val videos: List<VideoEntity>, val items: List<MediaItem>, val index: Int, val position: Long)

class WatchRequest(val ids: List<Long>, val start: Int)

/**
 * حالة المشغّل العامة: صفحة المشاهدة الكاملة، أو المشغّل المصغّر أسفل الشاشة، أو لا شيء.
 * المشغّل يعيش فوق التنقل، فيمكن تصفح المكتبة والفيديو يعمل مثل يوتيوب.
 */
object Watch {
    var request by mutableStateOf<WatchRequest?>(null)
    var minimized by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var controller by mutableStateOf<MediaController?>(null)

    /** تشغيل الصوت في الخلفية لهذه الجلسة فقط: يفعّله المستخدم بزر السماعة في المشغّل. */
    var backgroundAudio by mutableStateOf(false)

    /** النافذة العائمة (صورة داخل صورة) مفتوحة الآن. */
    var pip by mutableStateOf(false)

    /** إزاحة سحب الصفحة لأسفل بالبكسل أثناء تصغيرها بالإصبع. */
    var dragPx by mutableFloatStateOf(0f)

    /** عند التصغير بالسحب تكتمل الحركة قبل التصغير، فلا تُعاد حركة الخروج. */
    var skipExit by mutableStateOf(false)

    /** الطلب الذي حُمّلت عناصره في المشغّل فعلًا، حتى لا تُعاد القائمة عند فتح الصفحة من المصغّر. */
    var loaded: WatchRequest? = null

    fun open(ids: List<Long>, start: Int = 0) {
        request = WatchRequest(ids, start)
        minimized = false
        fullscreen = false
        backgroundAudio = false
        dragPx = 0f
    }

    fun close() {
        request = null
        minimized = false
        fullscreen = false
        loaded = null
        backgroundAudio = false
        dragPx = 0f
    }

    fun minimizeIfOpen() {
        if (request != null) {
            minimized = true
            fullscreen = false
        }
    }
}

private fun pipParams(video: VideoEntity, auto: Boolean): PictureInPictureParams? {
    if (Build.VERSION.SDK_INT < 26) return null
    // النظام يقبل النسب بين 1:2.39 و 2.39:1 فقط
    val ratio = if (video.width > 0 && video.height > 0) video.width.toFloat() / video.height else 16f / 9f
    val builder = PictureInPictureParams.Builder().setAspectRatio(Rational((ratio.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000))
    if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(auto)
    return builder.build()
}

private fun enterPip(activity: Activity, video: VideoEntity) {
    if (Build.VERSION.SDK_INT < 26) return
    if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
        toast(t("جهازك لا يدعم النافذة العائمة", "Picture-in-picture is not supported"))
        return
    }
    try {
        pipParams(video, false)?.let { activity.enterPictureInPictureMode(it) }
    } catch (e: IllegalStateException) {
        Repo.log("pip: ${e.message}")
    }
}

/** يربط المشغّل بخدمة التشغيل ويعرض صفحة المشاهدة الكاملة؛ يوضع فوق كل الشاشات. */
@Composable
fun WatchHost() {
    val open = Watch.request != null
    val context = LocalContext.current
    DisposableEffect(open) {
        if (!open) return@DisposableEffect onDispose { }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            try {
                if (!future.isCancelled) Watch.controller = future.get()
            } catch (e: Exception) {
                Repo.log("controller: ${e.message}")
                toast(t("تعذر تشغيل المشغل", "Could not start the player"))
                Watch.close()
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            // إغلاق المشغّل يوقف التشغيل، أما قفل الشاشة أو مغادرة التطبيق فلا
            Watch.controller?.let {
                it.stop()
                it.clearMediaItems()
            }
            Watch.controller = null
            MediaController.releaseFuture(future)
        }
    }
    // مغادرة التطبيق أو إطفاء الشاشة توقف التشغيل، إلا إذا فُعّل التشغيل في الخلفية (إعداد دائم أو زر السماعة)
    val activity = context.activity()
    DisposableEffect(open) {
        if (!open) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !Watch.pip && !Watch.backgroundAudio && !Repo.flag("background", false)) {
                Watch.controller?.pause()
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    val motion = LocalMotion.current
    val holder = remember { arrayOfNulls<WatchRequest>(1) }
    Watch.request?.let { holder[0] = it }
    val page = Watch.request ?: holder[0]
    val visible = Watch.request != null && !Watch.minimized
    LaunchedEffect(visible) {
        if (!visible) {
            Watch.dragPx = 0f
            Watch.skipExit = false
        }
    }
    val enter = if (motion.enabled) slideInVertically(tween(motion.ms(320), easing = FastOutSlowInEasing)) { it / 3 } +
        fadeIn(tween(motion.ms(260))) else EnterTransition.None
    val exit = if (motion.enabled && !Watch.skipExit && Watch.request != null) slideOutVertically(tween(motion.ms(260), easing = FastOutSlowInEasing)) { it } +
        fadeOut(tween(motion.ms(220))) else ExitTransition.None
    AnimatedVisibility(visible, enter = enter, exit = exit) {
        if (page != null) WatchPage(page)
    }
}

@Composable
private fun WatchPage(request: WatchRequest) {
    var data by remember(request) { mutableStateOf<Ready?>(null) }
    LaunchedEffect(request) {
        data = withContext(Dispatchers.IO) {
            val videos = request.ids.mapNotNull { Repo.library.byId(it) }
            val index = videos.indexOfFirst { it.id == request.ids.getOrNull(request.start) }.coerceAtLeast(0)
            val current = videos.getOrNull(index)
            if (current == null || !Storage.exists(current.uri)) null
            else Ready(videos, videos.map { mediaItem(it) }, index, Repo.library.history(current.uri)?.let { resumeAt(it.positionMs, it.durationMs) } ?: 0L)
        }
        if (data == null) {
            toast(t("الملف مفقود", "File is missing"))
            Watch.close()
        }
    }
    val ready = data
    val player = Watch.controller
    BackHandler(enabled = Watch.request != null && !Watch.minimized) {
        when {
            Watch.fullscreen -> Watch.fullscreen = false
            ready == null || player == null -> Watch.close()
            else -> Watch.minimized = true
        }
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            translationY = Watch.dragPx
            alpha = (1f - Watch.dragPx / size.height.coerceAtLeast(1f) * 0.6f).coerceIn(0.3f, 1f)
        }
    ) {
        if (ready == null || player == null) {
            Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) { CircularProgressIndicator() }
        } else Playing(request, ready, player)
        OpenSeparator()
    }
}

/** فاصل الفتح: خط ملون يمتد أعلى الصفحة لحظة فتح الفيديو ثم يتلاشى، ليعرف المستخدم أنه انتقل إلى المشغّل. */
@Composable
private fun OpenSeparator() {
    val motion = LocalMotion.current
    if (!motion.enabled) return
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(motion.ms(700), easing = FastOutSlowInEasing)) }
    if (progress.value < 1f) Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth(progress.value).height(3.dp).alpha(1f - progress.value * 0.8f)
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

/** المشغّل المصغّر أسفل الشاشة: ينزلق من الأسفل ويختفي بحركة ناعمة، والضغط عليه يفتح الصفحة. */
@Composable
fun MiniPlayer() {
    val motion = LocalMotion.current
    val holder = remember { arrayOfNulls<MediaController>(1) }
    Watch.controller?.let { holder[0] = it }
    val shown = Watch.request != null && Watch.minimized && Watch.controller != null
    val player = holder[0]
    val enter = if (motion.enabled) slideInVertically(tween(motion.ms(300), easing = FastOutSlowInEasing)) { it } +
        fadeIn(tween(motion.ms(240))) else EnterTransition.None
    val exit = if (motion.enabled && Watch.request != null) slideOutVertically(tween(motion.ms(240), easing = FastOutSlowInEasing)) { it } +
        fadeOut(tween(motion.ms(200))) else ExitTransition.None
    AnimatedVisibility(shown, enter = enter, exit = exit) {
        if (player != null) MiniBody(player)
    }
}

@Composable
private fun MiniBody(player: MediaController) {
    val m = uiSize(Repo.get("miniSize", "normal"))
    var title by remember(player) { mutableStateOf(player.mediaMetadata.title?.toString().orEmpty()) }
    var artist by remember(player) { mutableStateOf(player.mediaMetadata.artist?.toString().orEmpty()) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var progress by remember(player) { mutableFloatStateOf(0f) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                title = mediaMetadata.title?.toString().orEmpty()
                artist = mediaMetadata.artist?.toString().orEmpty()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            progress = if (player.duration > 0) (player.currentPosition.toFloat() / player.duration).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    Surface(Modifier.fillMaxWidth().pressFx(0.dp).clickable { Watch.minimized = false }, tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column {
            LinearProgressIndicator(
                progress = { progress }, Modifier.fillMaxWidth().height(2.dp),
                color = Color(0xFFFF2D55), trackColor = Color.Transparent, drawStopIndicator = {}
            )
            Row(Modifier.fillMaxWidth().height((64 * m).dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size((113 * m).dp, (63 * m).dp).background(Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            texturePlayerView(ctx).apply {
                                layoutDirection = View.LAYOUT_DIRECTION_LTR
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                this.player = player
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { it.player = null }
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    if (artist.isNotEmpty()) Text(
                        artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
                IconButton({ if (playing) player.pause() else player.play() }, Modifier.size((48 * m).dp)) {
                    Icon(
                        if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (playing) t("إيقاف", "Pause") else t("تشغيل", "Play"), Modifier.size((24 * m).dp)
                    )
                }
                IconButton({ Watch.close() }, Modifier.size((48 * m).dp)) { Icon(Icons.Default.Close, t("إغلاق", "Close"), Modifier.size((24 * m).dp)) }
            }
        }
    }
}

/** زر دائري للتحكم بحجم يتناسب مع حجم الشاشة. */
@Composable
private fun Ctl(icon: ImageVector, description: String, box: Dp, glyph: Dp, enabled: Boolean = true, active: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(box).pressFx(box / 2).clip(CircleShape).clickable(enabled = enabled, onClick = onClick), Alignment.Center) {
        Icon(
            icon, description, Modifier.size(glyph),
            tint = if (active) Color(0xFF6EA8FF) else Color.White.copy(alpha = if (enabled) 1f else 0.35f)
        )
    }
}

/** شريط التقدم: يسحب ويضغط، وعليه علامات الفصول. يُرسم دائمًا من اليسار لليمين كأي مشغل. */
@Composable
private fun SeekBar(position: Long, duration: Long, marks: List<Long>, scale: Float, onSeek: (Long) -> Unit, onTouch: () -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val fraction = if (dragging) drag else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val accent = Color(0xFFFF2D55)
    Box(
        Modifier.fillMaxWidth().height((30 * scale).dp)
            .pointerInput(duration) {
                detectTapGestures { offset ->
                    if (duration > 0) onSeek((offset.x / size.width * duration).toLong().coerceIn(0L, duration))
                }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        drag = (offset.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragging = false
                        if (duration > 0) onSeek((drag * duration).toLong())
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, delta ->
                        change.consume()
                        drag = (drag + delta / size.width).coerceIn(0f, 1f)
                        onTouch()
                    }
                )
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2
            val track = 3.dp.toPx() * scale
            drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, cy), Offset(size.width, cy), track, StrokeCap.Round)
            drawLine(accent, Offset(0f, cy), Offset(size.width * fraction, cy), track, StrokeCap.Round)
            if (duration > 0) marks.forEach { mark ->
                val x = size.width * (mark.toFloat() / duration)
                drawLine(Color.Black.copy(alpha = 0.7f), Offset(x, cy - track), Offset(x, cy + track), 2.dp.toPx())
            }
            drawCircle(accent, (if (dragging) 8.dp else 6.dp).toPx() * scale, Offset(size.width * fraction, cy))
        }
    }
}

private fun subtitleLabel(format: androidx.media3.common.Format, index: Int): String =
    format.label ?: format.language?.takeIf { it != "und" }?.let { languageName(it) } ?: (t("ترجمة ", "Subtitle ") + (index + 1))

@Composable
private fun Playing(request: WatchRequest, ready: Ready, player: MediaController) {
    val videos = ready.videos
    val context = LocalContext.current
    val activity = context.activity()
    val fresh = remember(request) { Watch.loaded !== request }
    var index by remember(request) {
        mutableIntStateOf(
            if (fresh) ready.index
            else videos.indexOfFirst { it.uri == player.currentMediaItem?.mediaId }.takeIf { it >= 0 } ?: ready.index
        )
    }
    val current = videos[index.coerceIn(0, videos.lastIndex)]
    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    var inPip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    val fullscreen = Watch.fullscreen
    val phoneLandscape = landscape && config.smallestScreenWidthDp < 600
    val immersive = fullscreen || inPip || phoneLandscape
    val sideBySide = !immersive && landscape
    var lockPortrait by remember { mutableStateOf(false) }
    var resize by remember {
        mutableIntStateOf(
            when (Repo.get("aspect", "fit")) {
                "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        )
    }
    var dialog by remember { mutableStateOf("") }
    var panelOpen by remember { mutableStateOf(false) }
    var commentsPage by remember { mutableStateOf(false) }
    var trackTick by remember { mutableIntStateOf(0) }
    val belowPanel = Repo.flag("videoPanelBelow", true)
    val scope = rememberCoroutineScope()
    val motionNow = LocalMotion.current
    val dens = LocalDensity.current.density
    var locked by remember { mutableStateOf(false) }
    var lockHint by remember { mutableStateOf(false) }
    val guardOn = Repo.flag("watchGuard", true)
    val infoState = rememberLazyListState()
    val sideState = rememberLazyListState()
    TapGuardOn(infoState)
    TapGuardOn(sideState)

    // إنهاء سحب الصفحة لأسفل: تصغير إن تجاوز العتبة، وإلا ارتداد ناعم
    suspend fun settleDrag() {
        val from = Watch.dragPx
        if (from <= 0f) return
        if (from > 90 * dens) {
            if (motionNow.enabled) animate(from, config.screenHeightDp * dens, animationSpec = tween(motionNow.ms(200), easing = FastOutSlowInEasing)) { value, _ -> Watch.dragPx = value }
            Watch.skipExit = true
            Watch.minimizeIfOpen()
        } else {
            if (motionNow.enabled) animate(from, 0f, animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)) { value, _ -> Watch.dragPx = value }
            Watch.dragPx = 0f
        }
    }
    // السحب لأسفل من منطقة الوصف والقائمة (وهي في أعلاها) يصغّر الصفحة مثل يوتيوب
    val pullOn = Repo.flag("pullMinimize", true)
    val pullDown = remember(pullOn) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (Watch.dragPx > 0f && available.y < 0f && source == NestedScrollSource.UserInput) {
                    val take = maxOf(available.y, -Watch.dragPx)
                    Watch.dragPx += take
                    return Offset(0f, take)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (pullOn && source == NestedScrollSource.UserInput && available.y > 0f) {
                    Watch.dragPx += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (Watch.dragPx > 0f) {
                    settleDrag()
                    return available
                }
                return Velocity.Zero
            }
        }
    }
    var loop by remember { mutableStateOf(Repo.flag("loop", false)) }
    var sleepMinutes by remember { mutableIntStateOf(Repo.get("sleepDefault", "0").toIntOrNull() ?: 0) }
    var volume by remember { mutableFloatStateOf(1f) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var buffering by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    var fast by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    val chapters = remember(current.id) { parseChapters(current.description, current.durationMs) }
    val chapter = if (chapters.isEmpty()) -1 else chapterIndex(chapters, position)
    val autoPip = Repo.flag("pip", true) && current.width > 0
    val wantsLandscape = current.width <= 0 || current.width >= current.height
    val shorts by remember { Repo.library.shorts() }.collectAsState(emptyList())

    LaunchedEffect(player, request) {
        if (Watch.loaded !== request) {
            Watch.loaded = request
            player.setMediaItems(ready.items, ready.index, ready.position)
            player.setPlaybackSpeed(Repo.get("speed", "1.0").toFloatOrNull() ?: 1f)
            val preferred = Repo.get("subPref", "")
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !Repo.flag("subtitles", true))
                .apply {
                    if (preferred.isNotEmpty()) setPreferredTextLanguage(preferred)
                    Repo.get("audioPref", "").takeIf { it.isNotEmpty() }?.let { setPreferredAudioLanguage(it) }
                }.build()
            player.prepare()
            player.play()
            index = ready.index
        }
    }
    LaunchedEffect(loop) { player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }
    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes > 0) {
            delay(sleepMinutes * 60_000L)
            player.pause()
            sleepMinutes = 0
            toast(t("توقف التشغيل بسبب مؤقت النوم", "Playback stopped by the sleep timer"))
        }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.takeIf { it > 0 } ?: 0L
            buffering = player.playbackState == Player.STATE_BUFFERING
            delay(if (controls) 250L else 800L)
        }
    }
    LaunchedEffect(controls, playing, touch) {
        if (controls && playing) {
            delay(3500)
            controls = false
        }
    }
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) {
            delay(900)
            hint = ""
        }
    }
    val latest by rememberUpdatedState(current)
    LaunchedEffect(current.id, playing) {
        if (Build.VERSION.SDK_INT >= 31) pipParams(current, autoPip && playing)?.let { activity.setPictureInPictureParams(it) }
    }
    LaunchedEffect(fullscreen, lockPortrait, wantsLandscape) {
        activity.requestedOrientation = when {
            fullscreen && wantsLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            lockPortrait && !fullscreen -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val hideBars = fullscreen || phoneLandscape
    LaunchedEffect(hideBars) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (hideBars) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                index = player.currentMediaItemIndex
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !Repo.flag("autoNext", true)) player.pause()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                trackTick++
            }

            override fun onPlayerError(error: PlaybackException) {
                val decoder = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                Repo.log("player: ${error.errorCodeName}")
                if (decoder) dialog = "decode"
                else toast(explainPlayerError(error.errorCodeName, error.message, Repo.get("lang", "ar") == "ar"))
            }
        }
        player.addListener(listener)
        val pipChanged = Consumer<PictureInPictureModeChangedInfo> { info ->
            inPip = info.isInPictureInPictureMode
            Watch.pip = info.isInPictureInPictureMode
            // إغلاق النافذة العائمة يوقف التشغيل
            if (!info.isInPictureInPictureMode && activity.lifecycle.currentState == Lifecycle.State.CREATED) player.pause()
        }
        activity.addOnPictureInPictureModeChangedListener(pipChanged)
        val leaving = Runnable {
            if (Build.VERSION.SDK_INT < 31 && Repo.flag("pip", true) && latest.width > 0 && player.isPlaying) enterPip(activity, latest)
        }
        activity.addOnUserLeaveHintListener(leaving)
        onDispose {
            player.removeListener(listener)
            Watch.pip = false
            activity.removeOnPictureInPictureModeChangedListener(pipChanged)
            activity.removeOnUserLeaveHintListener(leaving)
            if (Build.VERSION.SDK_INT >= 31) pipParams(latest, false)?.let { activity.setPictureInPictureParams(it) }
            val attributes = activity.window.attributes
            attributes.screenBrightness = -1f
            activity.window.attributes = attributes
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).show(WindowInsetsCompat.Type.systemBars())
        }
    }

    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = DocumentFile.fromSingleUri(context, uri)?.name.orEmpty().lowercase()
        val mime = when {
            name.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            name.endsWith(".ass") || name.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            name.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
            else -> null
        }
        val item = player.currentMediaItem
        if (mime == null || item == null) toast(t("اختر ملف SRT أو VTT أو ASS", "Choose an SRT, VTT or ASS file"))
        else {
            val at = player.currentPosition
            val where = player.currentMediaItemIndex
            player.replaceMediaItem(where, withSubtitle(item, uri, mime))
            player.seekTo(where, at)
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        }
    }

    fun exitFullscreen() {
        Watch.fullscreen = false
        // الهاتف في الوضع الأفقي: العودة للطولي يدويًا
        if (phoneLandscape) lockPortrait = true
    }

    // ---------- منطقة الفيديو: الصورة، الإيماءات، وأزرار التحكم المتناسبة مع الشاشة ----------
    val gesturesOn = Repo.flag("gestures", true)
    val seekMs = (Repo.get("seekSeconds", "10").toLongOrNull() ?: 10L).coerceIn(5L, 60L) * 1000
    val factor = gestureFactor(Repo.get("gestureSens", "normal"))
    // ---------- التقديم والترجيع بالنقر كاليوتيوب: نقرتان تبدآن، ثم كل نقرة تالية تزيد، والمجموع يظهر في جهة اللمس ----------
    var skipSide by remember { mutableIntStateOf(0) }
    var skipTotal by remember { mutableIntStateOf(0) }
    var skipTick by remember { mutableIntStateOf(0) }
    val chain = remember { LongArray(2) } // [0] نهاية نافذة النقر المتتابع، [1] وقت آخر نقرة متتابعة
    fun skip(direction: Int) {
        val end = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + direction * seekMs).coerceIn(0L, end))
        if (skipSide != direction) skipTotal = 0
        skipSide = direction
        skipTotal += (seekMs / 1000).toInt()
        skipTick++
        chain[0] = System.currentTimeMillis() + 700L
    }
    LaunchedEffect(skipTick) {
        if (skipTick > 0) {
            delay(700)
            skipTotal = 0
            skipSide = 0
        }
    }
    // ---------- مسارات الترجمة والصوت المتاحة الآن ----------
    val textGroups = remember(trackTick, index) { player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported } }
    val subsOff = remember(trackTick, index) { player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) }
    val subChoices = textGroups.mapIndexed { i, group ->
        TrackChoice(subtitleLabel(group.getTrackFormat(0), i), group.isSelected) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
        }
    }
    val audioGroups = remember(trackTick, index) { player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported } }
    val audioChoices = audioGroups.mapIndexed { i, group ->
        val format = group.getTrackFormat(0)
        val label = format.label ?: format.language?.takeIf { it != "und" }?.let { languageName(it) } ?: (t("مسار ", "Track ") + (i + 1))
        TrackChoice(label, group.isSelected) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
        }
    }
    val setSubsOff = {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }
    val toolItems = buildList {
        if (current.width > 0) add(HubItem(Icons.Default.PhotoCamera, t("لقطة", "Frame")) {
            val at = player.currentPosition
            val video = current
            dialog = ""
            io {
                Tools.saveFrame(video, at)
                toast(t("حُفظت اللقطة في المعرض (Pictures/OSAMA)", "Frame saved to the gallery (Pictures/OSAMA)"))
            }
        })
        add(HubItem(Icons.Default.ContentCut, t("قص", "Cut")) { dialog = "cut" })
        if (audioAvailable(current)) add(HubItem(Icons.Default.MusicNote, t("استخراج الصوت", "Extract audio")) { dialog = "audio" })
        if (Build.VERSION.SDK_INT >= 26 && current.width > 0) add(HubItem(Icons.Default.PictureInPicture, t("نافذة عائمة", "Floating")) { enterPip(activity, current) })
        add(HubItem(Icons.Default.Close, t("إغلاق التشغيل", "Stop playback")) { Watch.close() })
    }
    val panelState = VideoPanelState(
        speed = player.playbackParameters.speed, onSpeed = { player.setPlaybackSpeed(it); trackTick++ },
        subs = subChoices, subsOff = subsOff, onSubsOff = setSubsOff, onAddSub = { subtitlePicker.launch(arrayOf("*/*")) },
        audio = audioChoices,
        chapters = chapters, chapter = chapter, onChapter = { player.seekTo(it); player.play() },
        sleepMinutes = sleepMinutes, onSleep = { sleepMinutes = it },
        loop = loop, onLoop = { loop = it },
        resize = resize, onResize = { resize = it },
        volume = volume, onVolume = { volume = it; player.volume = it },
        tools = toolItems, video = current, onClose = { panelOpen = false }
    )
    val hubItems = buildList {
        add(HubItem(Icons.Default.Speed, t("السرعة", "Speed"), speedLabel(player.playbackParameters.speed)) { dialog = "speed" })
        add(HubItem(Icons.Default.ClosedCaption, t("الترجمة", "Subtitles"), if (subsOff || subChoices.none { it.selected }) t("إيقاف", "Off") else subChoices.first { it.selected }.label) { dialog = "subs" })
        if (audioChoices.size > 1) add(HubItem(Icons.Default.Audiotrack, t("الصوت", "Audio"), audioChoices.firstOrNull { it.selected }?.label.orEmpty()) { dialog = "audiotrack" })
        if (chapters.isNotEmpty()) add(HubItem(Icons.Default.Bookmark, t("الفصول", "Chapters")) { dialog = "chapters" })
        add(HubItem(Icons.Default.Bedtime, t("مؤقت النوم", "Sleep"), if (sleepMinutes > 0) "$sleepMinutes " + t("د", "min") else "", sleepMinutes > 0) { dialog = "sleep" })
        add(HubItem(Icons.Default.Repeat, t("تكرار", "Repeat"), "", loop) { loop = !loop })
        add(HubItem(Icons.Default.AspectRatio, t("نسبة العرض", "Aspect")) { dialog = "aspect" })
        add(HubItem(Icons.Default.VolumeUp, t("الصوت", "Volume")) { dialog = "volume" })
        add(HubItem(Icons.Default.AddCircle, t("ملف ترجمة", "Add subs")) { dialog = ""; subtitlePicker.launch(arrayOf("*/*")) })
        if (Repo.flag("showComments", true)) add(HubItem(Icons.Default.Comment, t("التعليقات", "Comments")) { dialog = ""; commentsPage = true })
        add(HubItem(Icons.Default.Build, t("أدوات", "Tools")) { dialog = "tools" })
    }
    // ---------- لوحات جانبية صغيرة فوق الفيديو بدل النوافذ التي تحجبه ----------
    val panels: @Composable (Dp, Dp) -> Unit = { w, h ->
        val close = { dialog = "" }
        when (dialog) {
            "speed" -> SidePanel(t("سرعة التشغيل", "Playback speed"), w, h, close) {
                var speed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
                SpeedPanelBody(speed) {
                    speed = it
                    player.setPlaybackSpeed(it)
                }
            }
            "sleep" -> SidePanel(t("مؤقت النوم", "Sleep timer"), w, h, close) {
                (listOf(0) + listOf(15, 30, 45, 60, 90)).forEach { minutes ->
                    PanelOption(
                        if (minutes == 0) t("إيقاف", "Off") else "$minutes " + t("دقيقة", "min"), sleepMinutes == minutes
                    ) { sleepMinutes = minutes; dialog = "" }
                }
            }
            "aspect" -> SidePanel(t("نسبة العرض", "Aspect ratio"), w, h, close) {
                listOf(
                    AspectRatioFrameLayout.RESIZE_MODE_FIT to t("احتواء", "Fit"),
                    AspectRatioFrameLayout.RESIZE_MODE_FILL to t("ملء الشاشة", "Fill"),
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to t("تكبير", "Zoom")
                ).forEach { (mode, label) -> PanelOption(label, resize == mode) { resize = mode; dialog = "" } }
            }
            "volume" -> SidePanel(t("مستوى الصوت", "Volume"), w, h, close) {
                VolumePanelBody(volume) { volume = it; player.volume = it }
            }
            "subs" -> SidePanel(t("الترجمة", "Subtitles"), w, h, close) {
                val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
                val off = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                if (groups.isEmpty()) Text(
                    t("لا توجد ترجمة داخل هذا الفيديو. يمكنك إضافة ملف ترجمة من إعدادات الفيديو.", "No subtitles in this video. You can add a subtitle file from video settings."),
                    color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(6.dp)
                ) else {
                    val picked = groups.indexOfFirst { it.isSelected }
                    PanelOption(t("إيقاف", "Off"), off || picked < 0) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        dialog = ""
                    }
                    groups.forEachIndexed { i, group ->
                        PanelOption(subtitleLabel(group.getTrackFormat(0), i), !off && i == picked) {
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
                            dialog = ""
                        }
                    }
                }
            }
            "hub" -> HubPanel(t("إعدادات الفيديو", "Video settings"), hubItems, h, close)
            "audiotrack" -> SidePanel(t("مسار الصوت", "Audio track"), w, h, close) {
                audioChoices.forEach { choice -> PanelOption(choice.label, choice.selected) { choice.pick(); dialog = "" } }
            }
            "comments" -> SidePanel(t("التعليقات", "Comments"), w, h, close) { CommentsList(current, light = false, limit = 25) }
            "tools" -> SidePanel(t("أدوات", "Tools"), w, h, close) {
                if (current.width > 0) PanelOption(t("حفظ لقطة من الفيديو", "Save a frame"), false) {
                    val at = player.currentPosition
                    val video = current
                    dialog = ""
                    io {
                        Tools.saveFrame(video, at)
                        toast(t("حُفظت اللقطة في المعرض (Pictures/OSAMA)", "Frame saved to the gallery (Pictures/OSAMA)"))
                    }
                }
                PanelOption(t("قص جزء من الفيديو", "Cut part of the video"), false) { dialog = "cut" }
                if (audioAvailable(current)) PanelOption(t("استخراج الصوت", "Extract audio"), false) { dialog = "audio" }
            }
            "chapters" -> SidePanel(t("الفصول", "Chapters"), w, h, close) {
                chapters.forEachIndexed { i, c ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { dialog = ""; player.seekTo(c.startMs); player.play() }.padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(fmtTime(c.startMs / 1000), Modifier.width(56.dp), color = if (i == chapter) Color(0xFF6EA8FF) else Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                        Text(c.title, color = if (i == chapter) Color(0xFF6EA8FF) else Color.White, fontSize = 13.sp, maxLines = 2)
                    }
                }
            }
        }
    }
    val video: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier.background(Color.Black)) {
            val s = playerControlScale(controlScale(minOf(maxWidth.value, maxHeight.value)), Repo.get("controlSize", "normal"), maxHeight.value)
            val big = (58 * s).dp
            val mid = (42 * s).dp
            val small = (38 * s).dp
            if (current.width == 0) Box(Modifier.fillMaxSize(), Alignment.Center) {
                Thumb(current.thumbnail, Modifier.fillMaxSize())
                Icon(Icons.Default.MusicNote, null, Modifier.size((56 * s).dp), tint = Color.White.copy(alpha = 0.8f))
            }
            AndroidView(
                factory = { ctx ->
                    texturePlayerView(ctx).apply {
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                        this.player = player
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setKeepContentOnPlayerReset(true)
                        keepScreenOn = Repo.flag("keepOn", true)
                        val scale = Repo.get("subSize", "1.0").toFloatOrNull() ?: 1f
                        subtitleView?.apply {
                            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
                            val foreground = when (Repo.get("subColor", "white")) {
                                "yellow" -> 0xFFFFEB3B
                                "cyan" -> 0xFF4DD0E1
                                else -> 0xFFFFFFFF
                            }.toInt()
                            val background = when (Repo.get("subBg", "outline")) {
                                "box" -> 0xAA000000
                                "solid" -> 0xFF000000
                                else -> 0x00000000
                            }.toInt()
                            val edge = if (background == 0) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE
                            setApplyEmbeddedStyles(false)
                            setStyle(CaptionStyleCompat(foreground, background, 0, edge, 0xFF000000.toInt(), null))
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.player = null },
                update = { it.resizeMode = resize }
            )
            // طبقة الإيماءات: ضغطة تُظهر الأزرار، ضغطتان تقدمان/ترجعان، ضغط مطول 2x، سحب رأسي
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(gesturesOn, seekMs) {
                        detectTapGestures(
                            onTap = {
                                // النقرة التي أضيفت للتو إلى سلسلة التقديم لا تُظهر الأزرار
                                if (System.currentTimeMillis() - chain[1] > 450L) {
                                    controls = !controls
                                    touch++
                                }
                            },
                            onDoubleTap = { offset ->
                                if (System.currentTimeMillis() - chain[1] <= 450L) {
                                    // نقرتان سريعتان داخل السلسلة: أُضيفتا في onPress
                                } else if (!gesturesOn) {
                                    controls = !controls
                                } else skip(if (offset.x < size.width / 2) -1 else 1)
                            },
                            onLongPress = { },
                            onPress = { offset ->
                                if (gesturesOn && System.currentTimeMillis() < chain[0]) {
                                    // السلسلة جارية: كل نقرة تزيد المدة فورًا
                                    chain[1] = System.currentTimeMillis()
                                    skip(if (offset.x < size.width / 2) -1 else 1)
                                    tryAwaitRelease()
                                } else if (gesturesOn) {
                                    val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis + 30) { tryAwaitRelease() }
                                    if (released == null) {
                                        val before = player.playbackParameters.speed
                                        player.setPlaybackSpeed(2f)
                                        fast = true
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            fast = false
                                            player.setPlaybackSpeed(before)
                                        }
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(gesturesOn, immersive, factor) {
                        if (!gesturesOn) return@pointerInput
                        val audio = activity.getSystemService(AudioManager::class.java)
                        var side = 0
                        var level = 0f
                        var total = 0f
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                total = 0f
                                side = 0
                                if (immersive) {
                                    side = if (offset.x > size.width / 2) 1 else 2
                                    level = if (side == 1) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                                        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    else activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                                }
                            },
                            onDragEnd = {
                                if (!immersive && side == 0) {
                                    if (total < -90 * dens && Repo.flag("swipeFull", true)) {
                                        // سحب سريع لأعلى يدخل ملء الشاشة
                                        lockPortrait = false
                                        Watch.fullscreen = true
                                    }
                                    scope.launch { settleDrag() }
                                }
                            },
                            onDragCancel = { scope.launch { settleDrag() } },
                            onVerticalDrag = { change, dy ->
                                change.consume()
                                total += dy
                                if (!immersive && side == 0) Watch.dragPx = total.coerceAtLeast(0f)
                                if (side != 0) {
                                    level = (level - factor * dy / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    if (side == 1) {
                                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0)
                                        hint = t("الصوت ", "Volume ") + (level * 100).toInt() + "%"
                                    } else {
                                        val attributes = activity.window.attributes
                                        attributes.screenBrightness = level.coerceAtLeast(0.02f)
                                        activity.window.attributes = attributes
                                        hint = t("السطوع ", "Brightness ") + (level * 100).toInt() + "%"
                                    }
                                }
                            }
                        )
                    }
            )
            if (!inPip && skipSide != 0 && skipTotal > 0) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.align(if (skipSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(horizontal = (36 * s).dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                            .padding(horizontal = (18 * s).dp, vertical = (12 * s).dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            (if (skipSide < 0) "-" else "+") + t("$skipTotal ثانية", "$skipTotal seconds"),
                            color = Color.White, fontSize = (16 * s).sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            if (!inPip && hint.isNotEmpty()) Text(
                hint, Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = Color.White, fontSize = (14 * s).sp
            )
            if (!inPip && fast) Text(
                "2x ⏩", Modifier.align(Alignment.TopCenter).padding(top = (10 * s).dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
                color = Color.White, fontSize = (13 * s).sp
            )
            if (!inPip && buffering && !controls) CircularProgressIndicator(
                Modifier.align(Alignment.Center).size((34 * s).dp), color = Color.White, strokeWidth = 3.dp
            )
            if (!inPip && controls) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))) {
                    Row(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = (4 * s).dp, vertical = (2 * s).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Ctl(
                            if (immersive) Icons.Default.FullscreenExit else Icons.Default.KeyboardArrowDown,
                            if (immersive) t("خروج من ملء الشاشة", "Exit fullscreen") else t("تصغير", "Minimize"), small, (26 * s).dp
                        ) {
                            touch++
                            if (immersive) exitFullscreen() else Watch.minimizeIfOpen()
                        }
                        Text(
                            if (immersive) current.title else "", Modifier.weight(1f).padding(horizontal = (6 * s).dp),
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = (14 * s).sp
                        )
                        if (Repo.flag("showLock", true)) Ctl(Icons.Default.Lock, t("قفل اللمس", "Lock touch"), small, (24 * s).dp) {
                            locked = true
                            controls = false
                            lockHint = true
                        }
                        Ctl(
                            Icons.Default.Headphones,
                            if (Watch.backgroundAudio) t("إيقاف التشغيل في الخلفية", "Turn off background playback")
                            else t("تشغيل الصوت في الخلفية", "Play audio in background"),
                            small, (24 * s).dp, active = Watch.backgroundAudio
                        ) {
                            touch++
                            Watch.backgroundAudio = !Watch.backgroundAudio
                            toast(
                                if (Watch.backgroundAudio) t("سيستمر الصوت عند إطفاء الشاشة أو الخروج من التطبيق", "Audio will keep playing when the screen is off or you leave the app")
                                else t("سيتوقف التشغيل عند الخروج من التطبيق", "Playback will pause when you leave the app")
                            )
                        }
                        Ctl(Icons.Default.ClosedCaption, t("الترجمة", "Subtitles"), small, (24 * s).dp) { touch++; dialog = "subs" }
                        Ctl(
                            Icons.Default.Tune, t("إعدادات الفيديو", "Video settings"), small, (24 * s).dp,
                            active = dialog == "hub" || (panelOpen && belowPanel && !immersive)
                        ) {
                            touch++
                            if (immersive || !belowPanel) dialog = if (dialog == "hub") "" else "hub"
                            else {
                                panelOpen = !panelOpen
                                if (panelOpen) scope.launch { infoState.animateScrollToItem(0) }
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy((18 * s).dp), verticalAlignment = Alignment.CenterVertically) {
                        Ctl(Icons.Default.SkipPrevious, t("السابق", "Previous"), mid, (30 * s).dp, player.hasPreviousMediaItem()) {
                            touch++
                            player.seekToPreviousMediaItem()
                        }
                        Box(Modifier.size(big).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable {
                            touch++
                            if (player.isPlaying) player.pause() else player.play()
                        }, Alignment.Center) {
                            if (buffering) CircularProgressIndicator(Modifier.size((34 * s).dp), color = Color.White, strokeWidth = 3.dp)
                            else Icon(
                                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (playing) t("إيقاف", "Pause") else t("تشغيل", "Play"), Modifier.size((40 * s).dp), tint = Color.White
                            )
                        }
                        Ctl(Icons.Default.SkipNext, t("التالي", "Next"), mid, (30 * s).dp, player.hasNextMediaItem()) {
                            touch++
                            player.seekToNextMediaItem()
                        }
                    }
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = (12 * s).dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                fmtTime(position / 1000) + " / " + fmtTime(duration.takeIf { it > 0 }?.div(1000) ?: (current.durationMs / 1000)),
                                color = Color.White, fontSize = (12 * s).sp
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${player.playbackParameters.speed}x",
                                Modifier.clip(RoundedCornerShape(6.dp)).clickable { touch++; dialog = "speed" }.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = Color.White, fontSize = (12 * s).sp
                            )
                            Ctl(
                                if (immersive) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                t("ملء الشاشة", "Fullscreen"), small, (24 * s).dp
                            ) {
                                touch++
                                if (immersive) exitFullscreen()
                                else {
                                    lockPortrait = false
                                    Watch.fullscreen = true
                                }
                            }
                        }
                        SeekBar(
                            position, duration.takeIf { it > 0 } ?: current.durationMs, chapters.drop(1).map { it.startMs }, s,
                            { player.seekTo(it) }, { touch++ }
                        )
                        Spacer(Modifier.height((4 * s).dp))
                    }
                }
            }
            if (!inPip) panels(maxWidth, maxHeight)
            if (commentsPage && !inPip) CommentsPage(current) { commentsPage = false }
        }
    }

    // ---------- صفحة المعلومات والمقترحات تحت الفيديو ----------
    var expanded by remember(current.id) { mutableStateOf(false) }
    val others = videos.withIndex().filter { it.index != index }
    val sortedShorts = remember(shorts, current.channel) { shorts.sortedByDescending { it.channel == current.channel } }
    val info: LazyListScope.() -> Unit = {
        item {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(current.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (current.channel.isNotEmpty()) Row(
                    Modifier.padding(vertical = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { openChannelInLibrary(current.channel) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChannelAvatar(current.channel, 36)
                    Text(current.channel, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.primary)
                }
                if (chapter >= 0) Row(
                    Modifier.fillMaxWidth().clickable { if (belowPanel) panelOpen = true else dialog = "chapters" }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Bookmark, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "  " + chapters[chapter].title, Modifier.weight(1f), maxLines = 1,
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge
                    )
                    Text(t("كل الفصول", "All chapters"), style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    listOf(
                        if (current.views > 0) shortCount(current.views) + t(" مشاهدة", " views") else "",
                        if (current.publishedAt > 0) fmtDate(current.publishedAt) else "",
                        fmtBytes(current.sizeBytes), if (current.height > 0) "${current.width}×${current.height}" else "",
                        if (current.publishedAt > 0) "" else fmtDate(current.addedAt)
                    ).filter { it.isNotEmpty() }.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                )
                val commentsOn = Repo.flag("showComments", true) && !(panelOpen && belowPanel)
                val commentsLabel = t("التعليقات", "Comments") + if (current.commentCount > 0) " (" + shortCount(current.commentCount) + ")" else ""
                if (current.description.isNotEmpty() && !(panelOpen && belowPanel)) DescriptionText(
                    current.description, expanded, { expanded = !expanded }, Modifier.padding(top = 8.dp),
                    onComments = if (commentsOn) ({ commentsPage = true }) else null, commentsLabel = commentsLabel
                ) else if (commentsOn) TextButton({ commentsPage = true }, Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Default.Comment, null, Modifier.size(18.dp))
                    Text("  $commentsLabel")
                }
            }
        }
        // لوحة إعدادات الفيديو تحل محل الوصف
        if (panelOpen && belowPanel) item { VideoPanel(panelState, Modifier.padding(bottom = 10.dp)) }
    }
    val suggestions: LazyListScope.() -> Unit = {
        if (others.isNotEmpty()) item {
            Text(
                t("فيديوهات أخرى", "More videos"), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
            )
        }
        val head = others.take(4)
        val tail = others.drop(4)
        val row: @Composable (IndexedValue<VideoEntity>) -> Unit = { entry ->
            val v = entry.value
            val open = {
                if ((!guardOn || TapGuard.ok()) && Watch.dragPx == 0f && !locked) {
                    player.seekToDefaultPosition(entry.index)
                    player.play()
                }
            }
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val thumbFirst = thumbFirst(Repo.get("thumbSide", "auto"), rtl)
            val mode = suggestionGesture(Repo.get("suggestOpen", "double"))
            val hint = if (mode == "double") t("اضغط مرتين لفتح الفيديو", "Double-tap to open the video")
            else t("اضغط مطوّلًا لفتح الفيديو", "Long-press to open the video")
            val thumb: @Composable () -> Unit = {
                Box {
                    Thumb(v.thumbnail, Modifier.size(150.dp, 84.dp))
                    Text(
                        fmtTime(v.durationMs / 1000),
                        Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            val details: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier) {
                    Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    if (v.channel.isNotEmpty()) Text(
                        v.channel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().pointerInput(mode, entry.index) {
                    detectTapGestures(
                        onTap = { if (mode == "tap") open() else if (TapGuard.ok()) hintOnce(hint) },
                        onDoubleTap = { if (mode == "double") open() },
                        onLongPress = { if (mode == "long") open() }
                    )
                }.padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                if (thumbFirst) {
                    thumb()
                    details(Modifier.weight(1f).padding(start = 10.dp))
                } else {
                    details(Modifier.weight(1f).padding(end = 10.dp))
                    thumb()
                }
            }
        }
        items(count = head.size, key = { "h${head[it].value.id}" }) { row(head[it]) }
        // الشورتس صف أفقي وسط القائمة مثل يوتيوب
        if (sortedShorts.isNotEmpty()) item {
            Column(Modifier.padding(vertical = 8.dp)) {
                SectionTitle(t("شورتس", "Shorts"), Icons.Default.Bolt, MaterialTheme.colorScheme.error)
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sortedShorts, key = { it.id }) { short ->
                        Box(
                            Modifier.width(110.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(12.dp)).clickable {
                                if (!guardOn || TapGuard.ok()) {
                                    val ids = sortedShorts.map { it.id }
                                    Watch.close()
                                    Nav.open(Screen.Shorts(ids, ids.indexOf(short.id).coerceAtLeast(0)))
                                }
                            }
                        ) {
                            Thumb(short.thumbnail, Modifier.matchParentSize())
                            Text(
                                short.title, Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(6.dp),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White, style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
        items(count = tail.size, key = { "t${tail[it].value.id}" }) { row(tail[it]) }
    }

    val aspect = watchAspect(current.width, current.height)
    Box(Modifier.fillMaxSize().background(if (immersive) Color.Black else MaterialTheme.colorScheme.background)) {
        when {
            immersive -> video(Modifier.fillMaxSize())
            sideBySide -> Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                Column(Modifier.weight(1.6f)) {
                    video(Modifier.fillMaxWidth().aspectRatio(aspect))
                    LazyColumn(Modifier.weight(1f).nestedScroll(pullDown), state = infoState) { info() }
                }
                LazyColumn(Modifier.weight(1f), state = sideState) { suggestions() }
            }
            else -> Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(Color.Black).statusBarsPadding()) {
                    video(Modifier.fillMaxWidth().aspectRatio(aspect))
                }
                LazyColumn(Modifier.weight(1f).navigationBarsPadding().nestedScroll(pullDown), state = infoState) {
                    info()
                    suggestions()
                }
            }
        }
        // قفل اللمس: يمنع أي ضغط بالخطأ، ويُفتح بالضغط المطوّل
        if (locked) {
            BackHandler { lockHint = true }
            LaunchedEffect(lockHint) {
                if (lockHint) {
                    delay(2000)
                    lockHint = false
                }
            }
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures(onTap = { lockHint = true }, onLongPress = { locked = false; lockHint = false })
                }
            ) {
                if (lockHint) Text(
                    t("🔒 اللمس مقفل — اضغط مطوّلًا لفتحه", "🔒 Touch locked — long-press to unlock"),
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp)
                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Color.White, fontSize = 14.sp
                )
            }
        }
    }

    when (dialog) {
        "cut" -> CutDialog(current, player.currentPosition / 1000) { dialog = "" }
        "audio" -> AudioFormatDialog(current) { dialog = "" }
        "decode" -> {
            val source = current.originalUrl.substringBefore('#')
            val canRedownload = source.startsWith("http") && current.height > 1080
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(t("جهازك لا يشغّل هذا الفيديو", "Your device cannot play this video")) },
                text = {
                    Text(
                        t(
                            "مفكّك الفيديو في هذا الجهاز لا يدعم هذه الدقة أو الصيغة (${current.width}×${current.height}، ${current.format.ifBlank { "?" }}). " +
                                "هذا يحدث غالبًا مع 4K بصيغة VP9 أو AV1، وقد يعمل الفيديو نفسه على جهاز آخر.",
                            "This device's video decoder does not support this resolution or format (${current.width}×${current.height}, ${current.format.ifBlank { "?" }}). " +
                                "It is common with 4K in VP9 or AV1, and the same file may play on another device."
                        ) + if (canRedownload) t(
                            "\n\nيمكنك استبدال الملف بنسخة 1080p تعمل على كل الأجهزة.",
                            "\n\nYou can replace the file with a 1080p copy that plays everywhere."
                        ) else ""
                    )
                },
                confirmButton = {
                    if (canRedownload) TextButton({
                        dialog = ""
                        val video = current
                        Watch.close()
                        io {
                            Storage.remove(video)
                            val thumb = Links.videoId(source)?.let { Links.thumb(it) }.orEmpty()
                            val result = Downloads.add(source, "1080", qualityName("1080"), video.title, video.channel, thumb, "Download/{channel}")
                            toast(addedMessage(result) + " • 1080p")
                        }
                    }) { Text(t("استبدال بنسخة 1080p", "Replace with 1080p")) }
                    else TextButton({ dialog = "" }) { Text(t("إغلاق", "Close")) }
                },
                dismissButton = { if (canRedownload) TextButton({ dialog = "" }) { Text(t("إبقاء الملف", "Keep the file")) } }
            )
        }
    }
}

/**
 * وصف الفيديو: يمكن تحديد أي جزء منه ونسخه بالضغط المطوّل، والروابط تظهر باللون الأزرق وتفتح في المتصفح.
 * الطي والتوسيع بزر منفصل حتى لا يتعارض مع التحديد.
 */
@Composable
fun DescriptionText(
    text: String, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier,
    onComments: (() -> Unit)? = null, commentsLabel: String = ""
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val linkColor = Color(0xFF4DA3FF)
    val styled = remember(text, linkColor) {
        buildAnnotatedString {
            for (part in splitLinks(text)) {
                val link = part.link
                if (link == null) append(part.text)
                else withLink(
                    LinkAnnotation.Url(
                        link,
                        TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    ) { openUrl(context, link) }
                ) { append(part.text) }
            }
        }
    }
    Column(modifier) {
        SelectionContainer {
            Text(
                styled, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onToggle) { Text(if (expanded) t("عرض أقل", "Show less") else t("عرض المزيد", "Show more")) }
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(text))
                toast(t("تم نسخ الوصف", "Description copied"))
            }) { Text(t("نسخ الكل", "Copy all")) }
            // زر التعليقات بجانب «عرض المزيد» و«نسخ الكل» بلون مختلف
            if (onComments != null) TextButton(onClick = onComments, colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF2E9E6B))) {
                Icon(Icons.Default.Comment, null, Modifier.size(18.dp))
                Text("  $commentsLabel")
            }
        }
    }
}
