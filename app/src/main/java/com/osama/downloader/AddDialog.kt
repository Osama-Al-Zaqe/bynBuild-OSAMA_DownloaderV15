package com.osama.downloader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val priorities get() = listOf(2 to t("أولوية عالية", "High"), 1 to t("عادية", "Normal"), 0 to t("منخفضة", "Low"))

@Composable
fun AddDialog(initial: String, folder: String, preview: FeedItem?, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var text by remember(initial) { mutableStateOf(initial) }
    var info by remember(initial) { mutableStateOf<LinkInfo?>(null) }
    var verified by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf("0") }
    var title by remember { mutableStateOf("") }
    var priority by remember { mutableIntStateOf(1) }
    var quality by remember { mutableStateOf(Repo.get("quality", "0")) }
    var extras by remember { mutableStateOf(defaultExtras()) }
    var message by remember { mutableStateOf("") }
    var analyzing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var dupAsk by remember { mutableStateOf<DupAsk?>(null) }
    var cutting by remember { mutableStateOf(false) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val links = text.lines().mapNotNull { Links.normalize(it) }.distinct()
    val single = links.singleOrNull()
    val listLink = single != null && (Links.isChannel(single) || Links.isPlaylist(single))

    fun failure(e: Exception) {
        message = if (!Net.online(context)) t("لا يوجد اتصال بالإنترنت", "No internet connection") else Engine.reason(e)
        Repo.log("add: ${e.message}")
    }

    fun show(found: LinkInfo) {
        if (title.isBlank() || title == info?.title) title = found.title
        val wanted = if (info == null) defaultQualityKey(single != null && Links.isShortLink(single), Repo.get("quality", "0"), Repo.get("qualityShorts", "")) else choice
        choice = closestKey(wanted, found.options.map { it.key })
        info = found
    }

    fun reset(value: String) {
        job?.cancel()
        text = value
        info = null
        title = ""
        message = ""
        verified = false
        analyzing = false
        cutting = false
        from = ""
        to = ""
    }

    /** المسار السريع أولًا؛ وإلا تظهر الجودات القياسية فورًا ريثما يجيب المحرك. */
    fun analyze(link: String) {
        reset(text)
        analyzing = true
        job = scope.launch {
            try {
                var found = withContext(Dispatchers.IO) { Fast.quickInfo(link) }
                if (found == null) {
                    if (Links.videoId(link) != null) {
                        val item = preview?.takeIf { Links.videoId(it.url) == Links.videoId(link) }
                            ?: withContext(Dispatchers.IO) { Fast.preview(link) }
                        if (item != null) show(
                            LinkInfo(item.url, item.title, item.channel, item.thumbnail, "", item.seconds, standardOptions())
                        )
                    }
                    found = withContext(Dispatchers.IO) { Engine.info(link).also { Fast.remember(link, it) } }
                }
                show(found)
                verified = true
                Recents.addLink(found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
            } finally {
                if (isActive) analyzing = false
            }
        }
    }

    LaunchedEffect(initial) {
        if (single != null && !listLink) analyze(single)
    }

    fun openList(url: String, playlist: Boolean) {
        onClose()
        val target = if (playlist) "https://www.youtube.com/playlist?list=${Links.playlistId(url)}" else Links.channelVideos(url)
        Nav.open(Screen.Remote(target, if (playlist) t("قائمة التشغيل", "Playlist") else t("القناة", "Channel"), playlist = playlist))
    }

    fun save(block: suspend () -> Unit) {
        saving = true
        message = ""
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
            } finally {
                saving = false
            }
        }
    }

    fun addMany() = save {
        val videos = links.filter { !Links.isChannel(it) && !Links.isPlaylist(it) }
        val summary = withContext(Dispatchers.IO) {
            Downloads.addAll(videos.map { FeedItem(it, "") }, quality, folder, "", extras)
        }
        val skipped = videos.size < links.size
        text = ""
        message = summary + if (skipped) t("\nأضف روابط القنوات والقوائم منفردة", "\nAdd channel/playlist links one at a time") else ""
    }

    fun download(found: LinkInfo) = save {
        val cut = if (cutting && choice != "extras") cutRange(from, to, found.seconds) else ""
        if (cut == null) {
            message = t(
                "وقت غير صحيح. اكتب مثلًا 1:30، والنهاية بعد البداية وداخل مدة الفيديو",
                "Invalid time. Use e.g. 1:30; end must be after start and within the video"
            )
        } else if (choice == "extras" && extras.isEmpty()) {
            more = true
            message = t("حدد ملفًا واحدًا على الأقل", "Select at least one file")
        } else {
            val result = withContext(Dispatchers.IO) {
                Downloads.add(
                    found.url, choice, qualityName(choice), title.ifBlank { found.title }, found.channel,
                    found.thumbnail, folder, extras = extras, priority = priority, cut = cut
                )
            }
            if (result == Added.NEW || result == Added.RESUMED) {
                toast(addedMessage(result))
                onClose()
            } else if (result == Added.EXISTS) {
                // الفيديو موجود: نعرض جودته الحالية ونترك الاختيار للمستخدم
                val existing = withContext(Dispatchers.IO) { Downloads.existing(found.url, choice, cut) }
                if (existing.isEmpty()) message = addedMessage(result)
                else dupAsk = DupAsk(found, choice, cut, existing)
            } else {
                message = addedMessage(result)
            }
        }
    }

    fun downloadAgain(ask: DupAsk, mode: DupMode) = save {
        val result = withContext(Dispatchers.IO) {
            Downloads.add(
                ask.found.url, ask.key, qualityName(ask.key), title.ifBlank { ask.found.title }, ask.found.channel,
                ask.found.thumbnail, folder, extras = extras, priority = priority, cut = ask.cut, dup = mode
            )
        }
        dupAsk = null
        toast(
            if (mode == DupMode.REPLACE && result == Added.NEW) t("سيُستبدل القديم بعد نجاح التنزيل", "The old copy will be replaced after the download succeeds")
            else addedMessage(result)
        )
        onClose()
    }

    dupAsk?.let { ask ->
        val keepQuality = ask.existing.joinToString("، ") { qualityOfVideo(it) }
        AlertDialog(
            onDismissRequest = { dupAsk = null },
            title = { Text(t("الفيديو موجود في مكتبتك", "This video is already in your library"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ask.found.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    Text(t("الموجود الآن: ", "Currently saved: ") + keepQuality)
                    Text(t("المطلوب الآن: ", "Requested now: ") + qualityName(ask.key))
                    Text(
                        t(
                            "«نسخة ثانية» تحتفظ بالقديمة والجديدة معًا (جودتان). «استبدال» ينزّل الجديدة ثم يحذف القديمة بعد نجاحها وتنتقل إليها المفضلة والقوائم والسجل.",
                            "“Second copy” keeps both (two qualities). “Replace” downloads the new one, then deletes the old one once it succeeds, moving favorites, lists and history to it."
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton({ downloadAgain(ask, DupMode.COPY) }, enabled = !saving) { Text(t("نسخة ثانية (أبقي القديمة)", "Second copy (keep the old)")) }
                    TextButton({ downloadAgain(ask, DupMode.REPLACE) }, enabled = !saving) { Text(t("استبدال القديمة بالجديدة", "Replace the old with the new")) }
                }
            },
            dismissButton = { TextButton({ dupAsk = null }) { Text(t("إلغاء", "Cancel")) } }
        )
    }

    val current = info
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("تنزيل من رابط", "Download from link"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(text, { reset(it) }, t("رابط، أو عدة روابط", "One or more links"), Icons.Default.Link, Modifier.fillMaxWidth(), lines = 4)
                TextButton({
                    val pasted = clipboard.getText()?.text
                    if (pasted == null) message = t("الحافظة فارغة", "Clipboard is empty") else reset(pasted)
                }) { Text(t("لصق من الحافظة", "Paste from clipboard")) }

                if (current != null) {
                    Row {
                        DurationThumb(current.thumbnail, current.seconds, Modifier.size(112.dp, 64.dp))
                        Column(Modifier.padding(horizontal = 8.dp)) {
                            Text(current.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                            Text(current.channel, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val options = current.options + Option(t("الملفات الإضافية فقط", "Extra files only"), "extras")
                    Select(
                        if (verified) t("الجودات المتاحة", "Available qualities") else t("جودات قياسية", "Standard qualities"),
                        options.map { it.key to it.label + if (it.size > 0) " • ~${fmtBytes(it.size)}" else "" },
                        choice, Modifier.fillMaxWidth()
                    ) { choice = it }
                    if (choice != "extras") {
                        Row(Modifier.fillMaxWidth().clickable { cutting = !cutting }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(cutting, { cutting = it })
                            Text(t("تنزيل جزء من الفيديو فقط", "Download only a part"))
                        }
                        if (cutting) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    from, { from = it }, Modifier.weight(1f), singleLine = true,
                                    label = { Text(t("من", "From")) }, placeholder = { Text("0:00") }
                                )
                                OutlinedTextField(
                                    to, { to = it }, Modifier.weight(1f), singleLine = true,
                                    label = { Text(t("إلى", "To")) },
                                    placeholder = { Text(if (current.seconds > 0) fmtTime(current.seconds) else "1:30") }
                                )
                            }
                            Text(
                                t("دقيقة:ثانية. قد يزيد القص أو ينقص ثوانيَ قليلة", "min:sec. The cut may be off by a few seconds"),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                if (analyzing || saving) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
                    if (analyzing) Text(
                        if (current == null) t("جارٍ التحليل…", "Analyzing…")
                        else t("جارٍ جلب الجودات الدقيقة، ويمكنك التنزيل الآن", "Fetching exact qualities; you can download now"),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                if (single != null && Links.playlistId(single) != null && !listLink) {
                    TextButton({ openList(single, true) }) { Text(t("عرض قائمة التشغيل كاملة", "Show whole playlist")) }
                }
                if (links.size > 1) {
                    Select(t("الجودة", "Quality"), qualityKeys.map { it to qualityName(it) }, quality, Modifier.fillMaxWidth()) { quality = it }
                    ExtrasChecks(extras) { extras = it }
                    Chips(priorities, priority) { priority = it }
                }
                if (current != null) {
                    Text(
                        t("سيُحفظ في: ", "Saves to: ") + "YouTube/" + folderParts(folder, current.channel).joinToString("/"),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary
                    )
                    Row(Modifier.fillMaxWidth().clickable { more = !more }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t("خيارات إضافية", "More options"), Modifier.weight(1f))
                        Icon(if (more) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    if (more) {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(t("اسم الملف", "File name")) })
                        if (current.description.isNotEmpty()) Text(
                            current.description, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall
                        )
                        ExtrasChecks(extras) { extras = it }
                        Chips(priorities, priority) { priority = it }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                {
                    val link = single
                    when {
                        links.size > 1 -> addMany()
                        link != null && listLink -> openList(link, Links.isPlaylist(link))
                        current != null -> download(current)
                        link != null -> analyze(link)
                    }
                },
                enabled = !saving && links.isNotEmpty() && (current != null || !analyzing)
            ) {
                Text(
                    when {
                        links.size > 1 -> t("إضافة الكل", "Add all")
                        listLink -> t("عرض الفيديوهات", "Show videos")
                        current != null -> t("بدء التنزيل", "Download")
                        else -> t("تحليل الرابط", "Analyze")
                    }
                )
            }
        },
        dismissButton = { TextButton(onClose) { Text(t("إغلاق", "Close")) } }
    )
}

/** طلب تكرار تنزيل فيديو موجود: ما اختاره المستخدم والنسخ الموجودة. */
private class DupAsk(val found: LinkInfo, val key: String, val cut: String, val existing: List<VideoEntity>)

/** وصف قصير لجودة فيديو محفوظ: الدقة (أو الصيغة للصوت) والحجم. */
fun qualityOfVideo(v: VideoEntity): String {
    val quality = if (v.height > 0) "${v.height}p" else v.format.uppercase()
    return if (v.sizeBytes > 0) "$quality • ${fmtBytes(v.sizeBytes)}" else quality
}
