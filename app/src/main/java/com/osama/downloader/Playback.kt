package com.osama.downloader

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun savePosition(uri: String, position: Long, duration: Long) {
    // الموضع يُحفظ كما هو ليظهر شريط المتابعة، والبدء من الأول عند النهاية يتم في resumeAt
    io { Repo.library.saveHistory(WatchHistoryEntity(uri, position, duration, System.currentTimeMillis())) }
}

/** عنصر يُرسل للخدمة: المعرّف هو مسار الملف، والبيانات تظهر في الإشعار. */
fun mediaItem(v: VideoEntity): MediaItem {
    val art = when {
        v.thumbnail.startsWith("/") -> Uri.fromFile(File(v.thumbnail))
        v.thumbnail.isNotEmpty() -> Uri.parse(v.thumbnail)
        else -> null
    }
    val extras = Bundle()
    extras.putLong("duration", v.durationMs)
    return MediaItem.Builder().setMediaId(v.uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(v.title).setArtist(v.channel).setArtworkUri(art).setExtras(extras).build())
        .build()
}

/** يضيف ترجمة اختارها المستخدم يدويًا. */
fun withSubtitle(item: MediaItem, uri: Uri, mime: String): MediaItem {
    val extras = Bundle()
    extras.putString("subtitle", uri.toString())
    extras.putString("mime", mime)
    return item.buildUpon().setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(extras).build()).build()
}

/** يبني العنصر القابل للتشغيل ويرفق الترجمات المنزّلة بجوار الفيديو. */
private fun playable(item: MediaItem): MediaItem {
    val uri = Uri.parse(item.mediaId)
    val subtitles = mutableListOf<MediaItem.SubtitleConfiguration>()
    val chosen = item.requestMetadata.extras?.getString("subtitle")
    if (chosen != null) {
        subtitles.add(
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(chosen))
                .setMimeType(item.requestMetadata.extras?.getString("mime"))
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        )
    } else if (Repo.flag("subtitles", true)) {
        // ملفات الترجمة بجانب الفيديو، سواء كان المسار مباشرًا أو في مجلد اختاره المستخدم (SAF)
        runCatching {
            val parent = Fs.parentOf(uri)
            val videoName = Fs.name(uri)
            if (parent != null && videoName.isNotEmpty()) {
                val entries = Fs.children(parent).filter { !it.dir }.associateBy { it.name }
                subtitleFilesFor(videoName, entries.keys.toList()).forEachIndexed { i, sub ->
                    val entry = entries[sub.name] ?: return@forEachIndexed
                    subtitles.add(
                        MediaItem.SubtitleConfiguration.Builder(entry.uri)
                            .setMimeType(if (sub.vtt) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                            .setLanguage(sub.language).setLabel(languageName(sub.language))
                            .setSelectionFlags(if (i == 0) C.SELECTION_FLAG_DEFAULT else 0)
                            .build()
                    )
                }
            }
        }.onFailure { Repo.log("subtitle scan: ${it.message}") }
    }
    return item.buildUpon().setUri(uri).setSubtitleConfigurations(subtitles).build()
}

private fun duration(item: MediaItem) = item.mediaMetadata.extras?.getLong("duration") ?: 0L

/** تشغيل يستمر والشاشة مقفولة، مع أزرار تحكم في الإشعار. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var lastCounted: String? = null
    private val tick = object : Runnable {
        override fun run() {
            session?.player?.let { if (it.isPlaying) save(it) }
            handler.postDelayed(this, 3000)
        }
    }

    private fun save(player: Player) {
        val item = player.currentMediaItem ?: return
        if (player.currentPosition > 0) savePosition(item.mediaId, player.currentPosition, duration(item))
    }

    override fun onCreate() {
        super.onCreate()
        val seek = (Repo.get("seekSeconds", "10").toLongOrNull() ?: 10L).coerceIn(5L, 60L) * 1000
        // إن فشل مفكك الفيديو الأول (دقة عالية أو صيغة غير مدعومة) يجرّب التالي، حتى البرمجي منها
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val player = ExoPlayer.Builder(this, renderers)
            // الملفات محلية: لا حاجة لانتظار ملء مخزن كبير قبل أول إطار
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 500, 1_000).build())
            .setSeekBackIncrementMs(seek).setSeekForwardIncrementMs(seek).build()
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        player.setWakeMode(C.WAKE_MODE_LOCAL)
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val left = oldPosition.mediaItemIndex != newPosition.mediaItemIndex || reason == Player.DISCONTINUITY_REASON_REMOVE
                val item = oldPosition.mediaItem
                if (left && item != null) savePosition(item.mediaId, oldPosition.positionMs, duration(item))
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.mediaId ?: return
                if (uri != lastCounted && player.isPlaying) {
                    lastCounted = uri
                    io { Repo.library.addPlay(uri) }
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
                scope.launch {
                    val position = withContext(Dispatchers.IO) { Repo.library.history(uri)?.let { resumeAt(it.positionMs, it.durationMs) } ?: 0L }
                    if (position > 0 && player.currentMediaItem?.mediaId == uri) player.seekTo(position)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) save(player)
                // يُحسب التشغيل مرة واحدة لكل فتح للفيديو (للترتيب بالأكثر تشغيلًا)
                val id = player.currentMediaItem?.mediaId
                if (isPlaying && id != null && id != lastCounted) {
                    lastCounted = id
                    io { Repo.library.addPlay(id) }
                }
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (timeline.isEmpty) lastCounted = null
            }

            override fun onPlayerError(error: PlaybackException) {
                Repo.log("player: ${error.errorCodeName}")
            }
        })
        val callback = object : MediaSession.Callback {
            override fun onAddMediaItems(
                mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
            ): ListenableFuture<MutableList<MediaItem>> {
                // لا يُسمح لتطبيقات أخرى بتشغيل ملفات من خلالنا
                val items = if (controller.packageName == packageName) mediaItems.map { playable(it) } else emptyList()
                return Futures.immediateFuture(items.toMutableList())
            }
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setCallback(callback).setSessionActivity(open).build()
        handler.post(tick)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        scope.cancel()
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }
}
