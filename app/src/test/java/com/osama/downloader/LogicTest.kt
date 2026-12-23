package com.osama.downloader

import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun linkValidation() {
        assertEquals("https://a.com/v.mp4", Links.normalize("  see https://a.com/v.mp4 now"))
        assertNull(Links.normalize("ftp://a.com/x"))
        assertNull(Links.normalize("hello"))
    }

    @Test fun youtubeDetection() {
        assertEquals("dQw4w9WgXcQ", Links.videoId("https://youtu.be/dQw4w9WgXcQ?si=1"))
        assertEquals("dQw4w9WgXcQ", Links.videoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=2"))
        assertEquals("dQw4w9WgXcQ", Links.videoId("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("PLabc_1", Links.playlistId("https://youtube.com/playlist?list=PLabc_1"))
        assertTrue(Links.isYouTube("https://r1.googlevideo.com/videoplayback"))
        assertFalse(Links.isYouTube("https://notyoutube.com/a.mp4"))
    }

    @Test fun channelAndPlaylistLinks() {
        assertTrue(Links.isChannel("https://www.youtube.com/@name"))
        assertFalse(Links.isChannel("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("https://youtube.com/@name/videos", Links.channelVideos("https://youtube.com/@name/featured?x=1"))
        assertTrue(Links.isPlaylist("https://youtube.com/playlist?list=PL1"))
        assertFalse(Links.isPlaylist("https://youtube.com/watch?v=dQw4w9WgXcQ&list=PL1"))
    }

    @Test fun progressLine() {
        val p = parseProgress("[download]  45.5% of ~ 10.00MiB at    1.50MiB/s ETA 00:05")!!
        assertEquals(45.5f, p.percent, 0.01f)
        assertEquals(10L * 1024 * 1024, p.total)
        assertEquals(1536L * 1024, p.speed)
        assertEquals(0L, parseProgress("[download] 100% of 2.00KiB in 00:00")!!.speed)
        assertNull(parseProgress("[Merger] Merging formats"))
    }

    @Test fun qualityAndFolders() {
        assertEquals("bv*+ba/b", formatSelector(0))
        assertTrue(formatSelector(1080).startsWith("bv*[height=1080]+ba/"))
        assertEquals(listOf("Download", "محمد"), folderParts("Download/{channel}", "محمد"))
        assertEquals(listOf("Download", "a_b", "قائمة"), folderParts("Download/{channel}/قائمة", "a/b"))
        assertEquals(listOf("Search", "صورة مريم"), folderParts("Search/صورة مريم", "x"))
    }

    @Test fun m3uList() {
        val items = Feeds.m3u("https://s.com/l/list.m3u", "#EXTM3U\n#EXTINF:-1,One\n1.mp4\nhttps://x.com/2.mp3\n")
        assertEquals(listOf("One", "2.mp3"), items.map { it.title })
        assertEquals("https://s.com/l/1.mp4", items[0].url)
    }

    @Test fun rssFeed() {
        val xml = """<?xml version="1.0"?><rss xmlns:itunes="x"><channel><title>Show</title><item><title>Ep</title>
            <enclosure url="https://a.com/e.mp3" type="audio/mpeg"/><itunes:duration>1:02:03</itunes:duration></item></channel></rss>"""
        val feed = Feeds.parse(xml.toByteArray())
        assertEquals("Show", feed.title)
        assertEquals("https://a.com/e.mp3", feed.items.single().url)
        assertEquals(3723L, feed.items.single().seconds)
    }

    @Test fun youtubeAtomFeed() {
        val xml = """<feed xmlns:yt="y" xmlns:media="m"><title>Chan</title><entry><yt:videoId>dQw4w9WgXcQ</yt:videoId>
            <title>T</title><author><name>Chan</name></author><published>2026-01-02T00:00:00Z</published></entry></feed>"""
        val item = Feeds.parse(xml.toByteArray()).items.single()
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", item.url)
        assertEquals("Chan", item.channel)
    }

    @Test fun formatting() {
        assertEquals("a_b_c", safeName("a/b:c"))
        assertEquals("video", safeName(" .. "))
        assertEquals("1.5 KB", fmtBytes(1536))
        assertEquals("1:01:01", fmtTime(3661))
        assertEquals(3723L, isoSeconds("PT1H2M3S"))
        assertEquals("my file.mp4", Links.fileName("https://a.com/x/my%20file.mp4?t=1"))
    }
}

class DesignLogicTest {
    private fun text(s: String) = mapOf("simpleText" to s)

    @Test fun searchResults() {
        val video = mapOf(
            "videoRenderer" to mapOf(
                "videoId" to "dQw4w9WgXcQ", "title" to mapOf("runs" to listOf(mapOf("text" to "عنوان"))),
                "ownerText" to text("قناة"), "lengthText" to text("١:٠٢:٠٣"), "publishedTimeText" to text("قبل يوم")
            )
        )
        val channel = mapOf(
            "channelRenderer" to mapOf(
                "channelId" to "UC1", "title" to text("C"),
                "thumbnail" to mapOf("thumbnails" to listOf(mapOf("url" to "//yt.com/a.jpg")))
            )
        )
        val lockup = mapOf(
            "lockupViewModel" to mapOf(
                "contentId" to "PL123", "contentType" to "LOCKUP_CONTENT_TYPE_PLAYLIST",
                "metadata" to mapOf("lockupMetadataViewModel" to mapOf("title" to mapOf("content" to "P")))
            )
        )
        val token = mapOf("continuationItemRenderer" to mapOf("continuationCommand" to mapOf("token" to "next")))
        val root = mapOf("contents" to listOf(video, channel, lockup, video, token))

        val videos = parseSearch(root, "video")
        assertEquals(1, videos.size)
        assertEquals("عنوان", videos[0].title)
        assertEquals("قناة", videos[0].channel)
        assertEquals(3723L, videos[0].seconds)
        assertEquals("https://yt.com/a.jpg", parseSearch(root, "channel").single().thumbnail)
        assertEquals("https://www.youtube.com/playlist?list=PL123", parseSearch(root, "playlist").single().url)
        assertEquals("next", searchContinuation(root))
        assertTrue(parseSearch(null, "video").isEmpty())
    }

    @Test fun qualities() {
        val list = videoQualities(
            listOf(FormatInfo(0, false, true, 10), FormatInfo(720, true, false, 100), FormatInfo(360, true, true, 40))
        )
        assertEquals(listOf(Quality(720, 110, true), Quality(360, 40, false)), list)
        val keys = listOf("0", "720", "360", "m4a")
        assertEquals("720", closestKey("1080", keys))
        assertEquals("360", closestKey("144", keys))
        assertEquals("m4a", closestKey("m4a", keys))
        assertEquals("0", closestKey("mp3", keys))
        assertEquals("extras", closestKey("extras", keys))
    }

    @Test fun recents() {
        assertEquals(listOf("b", "a"), pushRecent(listOf("a", "b", "c"), "b", 2) { it })
        assertEquals("قبل 5 دقائق", relativeTime(0, 5 * 60_000L, true))
        assertEquals("قبل 18 دقيقة", relativeTime(0, 18 * 60_000L, true))
        assertEquals("قبل ساعتين", relativeTime(0, 120 * 60_000L, true))
        assertEquals("now", relativeTime(0, 1000, false))
    }
}

class FeatureLogicTest {
    @Test fun clipTimes() {
        assertEquals(90L, parseClock("1:30"))
        assertEquals(90L, parseClock("1.30"))
        assertEquals(3723L, parseClock("١:٠٢:٠٣"))
        assertNull(parseClock("1:75"))
        assertNull(parseClock("abc"))
        assertEquals("60-120", cutRange("1:00", "2:00", 300))
        assertEquals("0-30", cutRange("", "30", 300))
        assertEquals("60-300", cutRange("1:00", "", 300))
        assertNull(cutRange("2:00", "1:00", 300))
        assertNull(cutRange("0", "10:00", 300))
        assertNull(cutRange("1:00", "", 0))
        assertEquals("[1.00-2.00]", cutLabel("60-120"))
    }

    @Test fun shortsAndAvatars() {
        assertTrue(isShort(1080, 1920, 45_000))
        assertFalse(isShort(1920, 1080, 45_000))
        assertFalse(isShort(1080, 1920, 600_000))
        assertFalse(isShort(0, 0, 45_000))
        assertEquals("UCab_1-x", channelIdIn("""{"videoId":"a","channelId":"UCab_1-x"}"""))
        assertEquals(
            "https://yt3.ggpht.com/a=s240-c-k",
            channelAvatarUrl("""<meta property="og:image" content="https://yt3.ggpht.com/a=s900-c-k">""")
        )
        assertNull(channelAvatarUrl("<html></html>"))
    }
}

class ChapterLogicTest {
    @Test fun chaptersFromDescription() {
        val text = "مقدمة\n0:00 البداية\n1:30 - الجزء الأول\n(5:00) الجزء الثاني\n1:02:03 النهاية"
        val c = parseChapters(text, 4_000_000)
        assertEquals(4, c.size)
        assertEquals(90_000L, c[1].startMs)
        assertEquals("الجزء الأول", c[1].title)
        assertEquals(3_723_000L, c[3].startMs)
    }

    @Test fun chaptersNeedZeroStartAndThree() {
        assertTrue(parseChapters("1:00 a\n2:00 b\n3:00 c", 0).isEmpty())
        assertTrue(parseChapters("0:00 a\n2:00 b", 0).isEmpty())
        assertTrue(parseChapters("0:00 a\n0:05 b\n2:00 c", 0).isEmpty())
    }

    @Test fun chaptersBeyondDurationAreDropped() {
        assertEquals(3, parseChapters("0:00 a\n1:00 b\n2:00 c\n9:00 d", 300_000).size)
    }

    @Test fun chapterIndexAndWatch() {
        val c = listOf(Chapter(0, "a"), Chapter(60_000, "b"), Chapter(120_000, "c"))
        assertEquals(0, chapterIndex(c, 59_999))
        assertEquals(1, chapterIndex(c, 60_000))
        assertEquals(2, chapterIndex(c, 999_999))
        assertEquals(-1, chapterIndex(emptyList(), 5))
        assertEquals(0.5f, watchFraction(50, 100), 0.001f)
        assertEquals(0f, watchFraction(5, 0), 0f)
        assertEquals(1f, watchFraction(500, 100), 0f)
    }

    @Test fun fileLabelFormats() {
        assertEquals("T", fileLabel("title", "T", "C", "20260102"))
        assertEquals("C - T", fileLabel("channel", "T", "C", ""))
        assertEquals("T", fileLabel("channel", "T", " ", ""))
        assertEquals("2026-01-02 T", fileLabel("date", "T", "C", "20260102"))
        assertEquals("T", fileLabel("date", "T", "C", "bad"))
        assertEquals(1.6f, gestureFactor("high"), 0f)
    }
}

class PackageLogicTest {
    @Test fun splitKeepsOrderAndLimit() {
        val parts = splitBySize(listOf(5L, 5L, 5L, 1L), 10L)
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), parts)
    }

    @Test fun hugeFileGetsItsOwnPart() {
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), splitBySize(listOf(1L, 50L, 1L), 10L))
        assertEquals(emptyList<List<Int>>(), splitBySize(emptyList(), 10L))
    }
}

class WatchLogicTest {
    @Test fun hms() {
        assertEquals(Triple(1L, 2L, 3L), secondsToHms(3723))
        assertEquals(3723L, hmsToSeconds(1, 2, 3))
        assertEquals(Triple(0L, 15L, 5L), secondsToHms(905))
    }

    @Test fun keepAndRemoveSegments() {
        assertEquals(listOf(90L to 915L), keepSegments(90, 915, 2000, false))
        assertEquals(listOf(0L to 90L, 915L to Long.MAX_VALUE), keepSegments(90, 915, 2000, true))
        assertEquals(listOf(915L to Long.MAX_VALUE), keepSegments(0, 915, 2000, true))
        assertEquals(listOf(0L to 90L), keepSegments(90, 3000, 2000, true))
        assertTrue(keepSegments(50, 50, 100, false).isEmpty())
        assertTrue(keepSegments(0, 100, 100, true).isEmpty())
    }

    @Test fun suggestionsOrder() {
        val all = listOf("a:1", "b:2", "a:3", "c:4", "a:5")
        val channel = { s: String -> s.substringBefore(':') }
        assertEquals(listOf("a:3", "a:1", "a:5", "b:2", "c:4"), orderByChannel(all, "a:3", channel))
        assertEquals(listOf("b:2", "a:1", "a:3", "c:4", "a:5"), orderByChannel(all, "b:2", channel))
    }

    @Test fun aspectAndScale() {
        assertEquals(16f / 9f, watchAspect(1080, 1920), 0.001f)
        assertEquals(16f / 9f, watchAspect(0, 0), 0.001f)
        assertEquals(2.4f, watchAspect(4000, 1000), 0.001f)
        assertEquals(1f, controlScale(360f), 0.001f)
        assertEquals(0.75f, controlScale(100f), 0.001f)
        assertEquals(1.5f, controlScale(1200f), 0.001f)
    }

    @Test fun directAddress() {
        assertEquals("192.168.1.5" to 41234, parseHostPort(" 192.168.1.5:41234 "))
        assertNull(parseHostPort("192.168.1.5"))
        assertNull(parseHostPort("192.168.1.300:41234"))
        assertNull(parseHostPort("192.168.1.5:80"))
        assertTrue(isPrivateIpv4("192.168.0.9"))
        assertTrue(isPrivateIpv4("10.1.2.3"))
        assertTrue(isPrivateIpv4("172.20.0.1"))
        assertFalse(isPrivateIpv4("8.8.8.8"))
        assertFalse(isPrivateIpv4("172.40.0.1"))
    }
}

class RestoreLogicTest {
    private fun file(vararg path: String, size: Long = 100) = LibFile(path.toList(), size)

    @Test fun groupsMediaWithCoverAndMeta() {
        val files = listOf(
            file("Download", "قناة", "فيديو 1.mp4"), file("Download", "قناة", "فيديو 1.JPG"),
            file("Download", "قناة", "فيديو 1.mp4$META_SUFFIX"),
            file("Download", "قناة", AVATAR_NAME), file("Download", "قناة", "صوت.m4a"),
            file("Download", "قناة", "صوت.m4a$META_SUFFIX"), file("Download", "قناة", "ملاحظات.txt"),
            file(".trash", "x.mp4"), file("Download", "قناة", ".trashed-1-a.mp4")
        )
        val groups = groupLibrary(files)
        assertEquals(listOf("صوت.m4a", "فيديو 1.mp4"), groups.map { it.media.name })
        val video = groups.first { it.media.name == "فيديو 1.mp4" }
        assertEquals("فيديو 1.JPG", video.cover?.name)
        assertEquals("فيديو 1.mp4$META_SUFFIX", video.meta?.name)
        assertNull(groups.first { it.media.name == "صوت.m4a" }.cover)
        assertEquals("صوت.m4a$META_SUFFIX", groups.first { it.media.name == "صوت.m4a" }.meta?.name)
    }

    @Test fun videoAndAudioWithSameBaseKeepOwnMeta() {
        val groups = groupLibrary(listOf(file("a", "x.mp4"), file("a", "x.m4a"), file("a", "x.mp4$META_SUFFIX")))
        assertNotNull(groups.first { it.media.name == "x.mp4" }.meta)
        assertNull(groups.first { it.media.name == "x.m4a" }.meta)
    }

    @Test fun avatarsAndPathGuess() {
        assertEquals("قناة", avatarChannel(file("Download", "قناة", AVATAR_NAME)))
        assertNull(avatarChannel(file("Download", "قناة", "a.jpg")))
        assertNull(avatarChannel(file(".x", AVATAR_NAME)))
        assertEquals("ch" to "", guessFromPath(listOf("Download", "ch")))
        assertEquals("ch" to "pl", guessFromPath(listOf("Download", "ch", "pl")))
        assertEquals("" to "", guessFromPath(listOf("Search", "term")))
        assertEquals("" to "", guessFromPath(emptyList()))
        assertEquals("other" to "list", guessFromPath(listOf("other", "list")))
    }

    @Test fun duplicateKeys() {
        val url = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
        assertEquals(identityKey(url, "A", 1, 720), identityKey(url, "B", 99, 720))
        assertNotEquals(identityKey(url, "A", 1, 720), identityKey(url, "A", 1, 1080))
        assertEquals(identityKey("", " Hello   World ", 5, 0), identityKey("", "hello world", 5, 0))
        assertNotEquals(identityKey("", "hello", 5, 0), identityKey("", "hello", 6, 0))
        assertEquals(fileKey("Clip", 10), fileKey("clip", 10))
    }

    @Test fun errorReasonsInArabic() {
        assertTrue(explainError("ERROR: Unable to download webpage: <urlopen error [Errno -2] Name or service not known>").contains("الإنترنت"))
        assertTrue(explainError("ERROR: [youtube] x: Sign in to confirm you’re not a bot").contains("تسجيل الدخول"))
        assertTrue(explainError("ERROR: Private video. Sign in if you've been granted access").contains("خاص"))
        assertTrue(explainError("java.io.IOException: No space left on device").contains("ممتلئة"))
        assertTrue(explainError("ERROR: HTTP Error 403: Forbidden").contains("403"))
        assertTrue(explainError("ERROR: Requested format is not available").contains("الجودة"))
        assertTrue(explainError("Something odd happened\nsecond line").contains("Something odd happened"))
        assertFalse(explainError("Something odd happened\nsecond line").contains("second line"))
        assertTrue(explainError("").isNotEmpty())
        assertTrue(explainError("HTTP Error 429", arabic = false).startsWith("Too many"))
    }

    @Test fun playerReasons() {
        assertTrue(explainPlayerError("ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES", null).contains("4K"))
        assertTrue(explainPlayerError("ERROR_CODE_IO_FILE_NOT_FOUND", null).contains("الملف"))
        assertTrue(explainPlayerError("ERROR_CODE_PARSING_CONTAINER_MALFORMED", null).contains("تالف"))
        assertTrue(explainPlayerError("ERROR_CODE_UNSPECIFIED", "Source error").contains("Source error"))
    }

    @Test fun partPlanning() {
        assertEquals(listOf(listOf(0, 1, 2)), planParts(listOf(900L, 900L, 900L), null))
        assertEquals(listOf(listOf(0, 1), listOf(2)), planParts(listOf(900L, 900L, 900L), 2000L))
        assertTrue(planParts(emptyList(), null).isEmpty())
    }
}

class LinkLogicTest {
    @Test fun splitsLinks() {
        val parts = splitLinks("شاهد https://example.com/a?b=1. وكذلك www.test.org/x، شكرا")
        assertEquals(listOf("https://example.com/a?b=1", "https://www.test.org/x"), parts.mapNotNull { it.link })
        assertEquals("https://example.com/a?b=1", parts[1].text)
        assertEquals(". وكذلك ", parts[2].text)
        assertEquals("www.test.org/x", parts[3].text)
        assertEquals("، شكرا", parts[4].text)
    }

    @Test fun keepsTextWithoutLinks() {
        assertEquals(listOf(TextPart("مرحبا بالعالم")), splitLinks("مرحبا بالعالم"))
        assertTrue(splitLinks("").isEmpty())
        assertTrue(splitLinks("http:// وحدها").all { it.link == null })
    }

    @Test fun joinedPartsEqualOriginal() {
        val text = "a (https://x.com/y) b\nhttp://z.io"
        assertEquals(text, splitLinks(text).joinToString("") { it.text })
        assertEquals(listOf("https://x.com/y", "http://z.io"), splitLinks(text).mapNotNull { it.link })
    }

    @Test fun speedIsClamped() {
        assertEquals(0.1f, clampSpeed(0.01f), 0.0001f)
        assertEquals(4f, clampSpeed(9f), 0.0001f)
        assertEquals(1.25f, clampSpeed(1.26f), 0.0001f)
    }
}

class TapGuardLogicTest {
    @Test fun blocksDuringAndRightAfterScroll() {
        assertFalse(tapAllowed(true, 10_000, 300))
        assertFalse(tapAllowed(false, 100, 300))
        assertTrue(tapAllowed(false, 300, 300))
        assertTrue(tapAllowed(true, 0, 0))
    }

    @Test fun settingToMillis() {
        assertEquals(0L, tapGuardMs("off"))
        assertEquals(300L, tapGuardMs("normal"))
        assertEquals(700L, tapGuardMs("strong"))
        assertEquals(300L, tapGuardMs("weird"))
    }
}

class GestureLogicTest {
    @Test fun swipeBetweenTabsRtl() {
        // العربية: السحب لليمين = التبويب التالي
        assertEquals(2, swipeTarget(1, 200f, true, 100f))
        assertEquals(0, swipeTarget(1, -200f, true, 100f))
        assertNull(swipeTarget(3, 200f, true, 100f))
        assertNull(swipeTarget(0, -200f, true, 100f))
    }

    @Test fun swipeBetweenTabsLtr() {
        assertEquals(2, swipeTarget(1, -200f, false, 100f))
        assertEquals(0, swipeTarget(1, 200f, false, 100f))
    }

    @Test fun smallOrSettingsTabIgnored() {
        assertNull(swipeTarget(1, 50f, true, 100f))
        assertNull(swipeTarget(4, 300f, true, 100f))
    }

    @Test fun hitTest() {
        assertTrue(pointInRect(10f, 10f, 0, 0, 20, 20))
        assertFalse(pointInRect(20f, 10f, 0, 0, 20, 20))
        assertFalse(pointInRect(-1f, 5f, 0, 0, 20, 20))
    }

    @Test fun previewStart() {
        assertEquals(0L, previewStartMs(15_000))
        assertEquals(60_000L, previewStartMs(300_000))
    }
}

class SizeLogicTest {
    @Test fun sizeFactors() {
        assertEquals(0.8f, uiSize("small"), 0.001f)
        assertEquals(1f, uiSize("normal"), 0.001f)
        assertEquals(1.25f, uiSize("large"), 0.001f)
        assertEquals(1.5f, uiSize("xl"), 0.001f)
        assertEquals(1f, uiSize("junk"), 0.001f)
    }

    @Test fun controlScaleCappedByHeight() {
        // فيديو طولي ارتفاعه 200dp: لا تكبر الأزرار فوق ما يتسع
        assertEquals(200f / 170f, playerControlScale(1f, "xl", 200f), 0.001f)
        // شاشة كاملة ارتفاعها 400dp: التكبير كامل
        assertEquals(1.5f, playerControlScale(1f, "xl", 400f), 0.001f)
        assertEquals(0.8f, playerControlScale(1f, "small", 400f), 0.001f)
    }
}

class IconImageLogicTest {
    @org.junit.Test fun squareCropLandscape() {
        val r = squareCrop(4000, 3000)
        org.junit.Assert.assertArrayEquals(intArrayOf(500, 0, 3000), r)
    }
    @org.junit.Test fun squareCropPortraitAndSquare() {
        org.junit.Assert.assertArrayEquals(intArrayOf(0, 250, 1000), squareCrop(1000, 1500))
        org.junit.Assert.assertArrayEquals(intArrayOf(0, 0, 512), squareCrop(512, 512))
    }
    @org.junit.Test fun squareCropDegenerate() {
        org.junit.Assert.assertEquals(1, squareCrop(0, 0)[2])
    }
    @org.junit.Test fun sampleSizeKeepsTarget() {
        org.junit.Assert.assertEquals(1, sampleSizeFor(300, 300, 256))
        org.junit.Assert.assertEquals(4, sampleSizeFor(4000, 3000, 512))
        org.junit.Assert.assertEquals(1, sampleSizeFor(100, 5000, 256))
    }

    @Test fun sortKeysAreWhitelisted() {
        assertEquals("added_desc", sortKeyOrDefault("DROP TABLE videos"))
        LIB_SORTS.forEach { key -> assertTrue(key, sortSql(key).isNotBlank()) }
        assertEquals("v.addedAt DESC", sortSql("nonsense"))
        assertTrue(sortSql("watched_desc").contains("history"))
        assertTrue(sortSql("pub_desc").startsWith("(v.publishedAt = 0) ASC"))
    }

    @Test fun thumbnailSide() {
        assertTrue(thumbFirst("auto", true)); assertTrue(thumbFirst("auto", false))
        assertTrue(thumbFirst("right", true)); assertFalse(thumbFirst("right", false))
        assertTrue(thumbFirst("left", false)); assertFalse(thumbFirst("left", true))
    }

    @Test fun uploadDateAndCounts() {
        assertEquals(1706659200000L, parseUploadDate("20240131"))
        assertEquals(0L, parseUploadDate("2024-01-31"))
        assertEquals(0L, parseUploadDate("20241301"))
        assertEquals("999", shortCount(999)); assertEquals("1.2K", shortCount(1250)); assertEquals("3.4M", shortCount(3_400_000))
        assertEquals("1M", shortCount(1_000_000))
    }

    @Test fun languageListsAndFormats() {
        assertEquals(listOf("ar", "en", "pt-br"), cleanLangList("ar, en،AR pt-BR ; --exec $(x)"))
        assertEquals(formatSelector(720), formatWithAudioLangs(720, emptyList()))
        val one = formatWithAudioLangs(0, listOf("ar"))
        assertTrue(one.startsWith("bv*+ba[language^=ar]/")); assertTrue(one.endsWith(formatSelector(0)))
        val two = formatWithAudioLangs(1080, listOf("ar", "en"))
        assertTrue(two.startsWith("bv*[height<=1080]+ba[language^=ar]+ba[language^=en]/"))
        assertTrue(two.contains("/bv*[height<=1080]+ba[language^=en]/"))
    }

    @Test fun subtitleSiblings() {
        val found = subtitleFilesFor(
            "My Video.mp4",
            listOf("My Video.mp4", "My Video.en.srt", "My Video.ar.srt", "My Video.txt", "Other.ar.srt", "My Video.info.json", "My Video.fr.vtt")
        )
        assertEquals(listOf("My Video.ar.srt", "My Video.en.srt", "My Video.fr.vtt"), found.map { it.name })
        assertEquals("ar", found.first().language)
        assertTrue(found.last().vtt)
        assertEquals("double", suggestionGesture("???"))
        assertEquals("long", suggestionGesture("long"))
    }

    @Test fun extraLanguagesAndSideFiles() {
        assertEquals(listOf("ar", "en"), extraLangs(setOf("subs", "sl:ar+en"), "sl"))
        assertNull(extraLangs(setOf("subs"), "sl"))
        assertEquals(emptyList<String>(), extraLangs(setOf("al:"), "al"))
        assertEquals("al:ar+en", langToken("al", listOf("ar", "en")))
        assertTrue(isSideDownload("[download] Destination: /x/media.ar.vtt"))
        assertFalse(isSideDownload("[download] Destination: /x/media.f137.mp4"))
        assertEquals("العربية", languageName("ar"))
        assertEquals("English (US)", languageName("en-US"))
        assertEquals("xx", languageName("xx"))
    }
}

class FullBackupLogicTest {
    @Test fun picksNewestSetInOrder() {
        val names = listOf(
            "OSAMA-Full-20261201-1000-part-1-of-1.zip", "OSAMA-Full-20261201-1000-data.zip",
            "OSAMA-Full-20261223-1100-part-10-of-10.zip", "OSAMA-Full-20261223-1100-part-2-of-10.zip",
            "OSAMA-Full-20261223-1100-part-1-of-10.zip", "OSAMA-Full-20261223-1100-data.zip", "notes.txt"
        )
        val set = findFullBackup(names)!!
        assertEquals("20261223-1100", set.stamp)
        assertEquals("OSAMA-Full-20261223-1100-data.zip", set.data)
        assertEquals(listOf(1, 2, 10), set.parts.map { Regex("part-(\\d+)-").find(it)!!.groupValues[1].toInt() })
        assertEquals(10, set.expected)
        assertEquals(listOf(3, 4, 5, 6, 7, 8, 9), set.missing)
    }

    @Test fun noBackupInFolder() {
        assertNull(findFullBackup(listOf("a.zip", "OSAMA-backup.zip", "OSAMA-Full-x-part-1-of-1.zip")))
    }

    @Test fun dataOnlyAndComplete() {
        val set = findFullBackup(listOf("OSAMA-Full-20261223-1100-data.zip"))!!
        assertTrue(set.parts.isEmpty())
        assertEquals(0, set.expected)
        val full = findFullBackup(listOf("OSAMA-Full-20261223-1100-part-2-of-2.zip", "OSAMA-Full-20261223-1100-part-1-of-2.zip"))!!
        assertTrue(full.missing.isEmpty())
        assertNull(full.data)
    }
}

class ShortQualityLogicTest {
    @Test fun shortLinksAndDefaults() {
        assertTrue(Links.isShortLink("https://www.youtube.com/shorts/abc123DEF45"))
        assertFalse(Links.isShortLink("https://www.youtube.com/watch?v=abc123DEF45"))
        assertFalse(Links.isShortLink("https://example.com/shorts/x"))
        assertEquals("480", defaultQualityKey(true, "1080", "480"))
        assertEquals("1080", defaultQualityKey(true, "1080", ""))
        assertEquals("1080", defaultQualityKey(false, "1080", "480"))
    }
}

class CommentAvatarLogicTest {
    @Test fun firstLetterOfName() {
        assertEquals("A", avatarLetter("ahmed"))
        assertEquals("أ", avatarLetter("@أحمد"))
        assertEquals("?", avatarLetter("   "))
        assertEquals("?", avatarLetter(""))
        assertEquals("😀", avatarLetter("😀 fun"))
    }
}
