package com.osama.downloader

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** «مشاركة» من يوتيوب: يبدأ التنزيل بالجودة الافتراضية دون فتح أي شاشة. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val url = Links.normalize(text)
        val id = url?.let { Links.videoId(it) }
        if (id != null && Repo.flag("quickShare", true)) {
            io {
                val key = defaultQualityKey(url != null && Links.isShortLink(url), Repo.get("quality", "0"), Repo.get("qualityShorts", ""))
                if (Downloads.existing(Links.watchUrl(id), key).isNotEmpty()) {
                    // موجود من قبل: نفتح التطبيق ليسأل المستخدم (إلغاء/نسخة ثانية/استبدال)
                    runOnUiThread { openApp(text); finish() }
                } else {
                    quickDownload(id, key)
                    runOnUiThread { finish() }
                }
            }
        } else {
            openApp(text)
            finish()
        }
    }

    private fun openApp(text: String) = startActivity(
        Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    private suspend fun quickDownload(id: String, key: String) {
        val started = QuickDownload.start(Links.watchUrl(id)) ?: return
        toast(addedMessage(started.first) + " • " + qualityName(started.second))
    }
}

/** تنزيل سريع بالإعدادات الافتراضية (الجودة والإضافات والمجلد) دون تحليل أو حوار. */
object QuickDownload {
    /** يعيد نتيجة الإضافة ومفتاح الجودة المستعمل، أو null إن لم يكن الرابط فيديو يوتيوب. */
    suspend fun start(link: String): Pair<Added, String>? {
        val id = Links.videoId(link) ?: return null
        val url = Links.watchUrl(id)
        val key = defaultQualityKey(Links.isShortLink(link), Repo.get("quality", "0"), Repo.get("qualityShorts", ""))
        val result = Downloads.add(url, key, qualityName(key), "", "", Links.thumb(id), "Download/{channel}")
        if (result == Added.NEW) Fast.preview(url)?.let { found ->
            val entry = Repo.downloads.byUrl(if (isAudioKey(key)) "$url#audio" else url)
            if (entry != null && entry.title == url) Repo.downloads.setTitle(entry.id, found.title)
        }
        return result to key
    }
}
