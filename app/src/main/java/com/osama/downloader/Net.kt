package com.osama.downloader

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class SourceData(val url: String, val name: String, val image: String, val kind: String, val items: List<FeedItem>)

object Net {
    fun online(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun open(url: String): HttpURLConnection {
        var current = url
        repeat(8) {
            if (!current.startsWith("http", true)) throw IOException("Invalid URL")
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "OsamaDownloader/1.1 (Android)")
            if (c.responseCode !in listOf(301, 302, 303, 307, 308)) return c
            val location = c.getHeaderField("Location") ?: throw IOException("Redirect without location")
            c.disconnect()
            current = resolveUrl(current, location)
        }
        throw IOException("Too many redirects")
    }

    private fun bytes(url: String, limit: Int = 8_000_000): ByteArray {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > limit) throw IOException(t("الاستجابة أكبر من المسموح", "Response too large"))
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    /** قائمة تشغيل: يوتيوب أو M3U أو RSS. قناة: يوتيوب أو RSS. */
    fun loadSource(url: String, channel: Boolean): SourceData {
        if (Links.isYouTube(url)) {
            val target = if (channel) {
                if (!Links.isChannel(url)) throw IOException(t("ليس رابط قناة", "Not a channel link"))
                Links.channelVideos(url)
            } else {
                val id = Links.playlistId(url) ?: throw IOException(t("ليس رابط قائمة تشغيل", "Not a playlist link"))
                "https://www.youtube.com/playlist?list=$id"
            }
            val (title, items) = Engine.list(target, 100)
            return SourceData(target, title.ifEmpty { target }, items.firstOrNull()?.thumbnail.orEmpty(), "youtube", items)
        }
        val data = bytes(url)
        val head = String(data, Charsets.UTF_8)
        val fallback = Links.fileName(url).ifBlank { URL(url).host }
        if (head.trimStart('﻿', ' ', '\r', '\n').startsWith("#EXTM3U") || url.substringBefore('?').endsWith(".m3u", true)) {
            if (head.contains("#EXT-X-")) throw IOException(t("هذا بث HLS؛ أضفه كرابط تنزيل", "This is an HLS stream; add it as a download"))
            val items = Feeds.m3u(url, head)
            if (items.isEmpty()) throw IOException(t("القائمة فارغة", "Empty list"))
            return SourceData(url, fallback, "", "m3u", items)
        }
        val feed = runCatching { Feeds.parse(data) }.getOrElse {
            throw IOException(t("الرابط ليس خلاصة RSS أو قائمة M3U صالحة", "Not a valid RSS feed or M3U list"))
        }
        if (feed.items.isEmpty()) throw IOException(t("لا توجد ملفات وسائط في الخلاصة", "No media files in feed"))
        return SourceData(url, feed.title.ifEmpty { fallback }, feed.image, "feed", feed.items)
    }
}
