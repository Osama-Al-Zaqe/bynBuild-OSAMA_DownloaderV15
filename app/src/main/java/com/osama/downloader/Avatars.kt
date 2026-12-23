package com.osama.downloader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** صور القنوات: تُجلب مرة واحدة وتُحفظ داخل التطبيق باسم القناة. */
object Avatars {
    var version by mutableIntStateOf(0)
        private set
    private val tried = ConcurrentHashMap<String, Boolean>()

    /** يُنبّه الواجهات إلى صورة جديدة كُتبت من خارج الجلب (مثل استيراد حزمة). */
    fun refresh() {
        version++
    }

    fun file(channel: String) = File(File(Repo.app.filesDir, "avatars"), safeName(channel) + ".jpg")

    /** حاجبة. أي فشل يُسجل ولا يوقف التنزيل. */
    fun fetch(channel: String, videoId: String?, channelId: String = "") {
        if (channel.isBlank() || file(channel).exists() || tried.put(channel, true) != null) return
        try {
            val id = channelId.takeIf { it.startsWith("UC") }
                ?: videoId?.let { channelIdIn(Fast.page("https://www.youtube.com/watch?v=$it")) }
                ?: return
            val image = channelAvatarUrl(Fast.page("https://www.youtube.com/channel/$id")) ?: return
            val connection = URL(image).openConnection()
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            val bytes = connection.getInputStream().use { it.readBytes() }
            val target = file(channel)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            version++
        } catch (e: Exception) {
            tried.remove(channel)
            Repo.log("avatar: ${e.message}")
        }
    }
}

@Composable
fun ChannelAvatar(channel: String, size: Int, modifier: Modifier = Modifier) {
    val version = Avatars.version
    val image = remember(channel, version) { Avatars.file(channel).takeIf { channel.isNotBlank() && it.exists() } }
    Box(modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
        if (image != null) AsyncImage(
            model = image, contentDescription = channel, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop
        ) else Text(channel.ifBlank { "?" }.take(1), color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** يجلب تلقائيًا صور القنوات والأغلفة الناقصة عند وجود إنترنت (يتحكم به إعداد «جلب الصور تلقائيًا»). */
object AutoArt {
    @Volatile private var running = false

    /** يعيد عدد الصور التي جُلبت في هذه الجولة. */
    suspend fun run(): Int = withContext(Dispatchers.IO) {
        if (running || !Net.online(Repo.app)) return@withContext 0
        running = true
        try {
            var count = 0
            for (name in Repo.library.channelNames().first()) {
                if (Avatars.file(name).exists()) continue
                val url = Repo.library.urlOfChannel(name)
                if (url != null && Links.isYouTube(url)) {
                    Avatars.fetch(name, Links.videoId(url))
                    if (Avatars.file(name).exists()) count++
                }
            }
            count + Storage.fetchCoversOnline()
        } catch (e: Exception) {
            Repo.log("autoart: ${e.message}")
            0
        } finally {
            running = false
        }
    }
}
