package com.osama.downloader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private var sourcesTab by mutableIntStateOf(0)

private fun RemoteItemEntity.feed() = FeedItem(url, title, channel, thumbnail, published, seconds)

private fun FeedItem.subtitle() =
    listOf(channel, if (seconds > 0) fmtTime(seconds) else "", published).filter { it.isNotEmpty() }.joinToString(" • ")

private fun save(item: FeedItem, list: String) = io { Repo.toggleFavorite(item.url, list, item.title, item.channel, item.thumbnail) }

@Composable
private fun ItemRow(
    item: FeedItem, extra: String = "", folder: String = "Download/{channel}", trailing: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var details by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), onClick = { details = true }, padding = 8) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DurationThumb(item.thumbnail, item.seconds, Modifier.size(124.dp, 72.dp))
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                if (item.channel.isNotEmpty()) Text(item.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = colors.secondary)
                if (item.published.isNotEmpty()) Text(item.published, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                if (extra.isNotEmpty()) Text(extra, style = MaterialTheme.typography.labelSmall, color = colors.tertiary)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton({ Nav.add(item.url, folder, item) }, Modifier.size(38.dp).clip(CircleShape).background(colors.primary)) {
                    Icon(Icons.Default.Download, t("تنزيل", "Download"), Modifier.size(20.dp), tint = Color.White)
                }
                trailing()
            }
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false },
        confirmButton = {
            Button({ details = false; Nav.add(item.url, folder, item) }) { Text(t("تنزيل (كل الجودات)", "Download (all qualities)")) }
        },
        dismissButton = { TextButton({ details = false }) { Text(t("إغلاق", "Close")) } },
        title = { Text(item.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DurationThumb(item.thumbnail, item.seconds, Modifier.fillMaxWidth().height(160.dp))
                Text(item.subtitle())
                TextButton({ openUrl(context, item.url) }) { Text(t("فتح الرابط", "Open link")) }
                TextButton({ save(item, "fav") }) { Text(t("المفضلة", "Favorite")) }
                TextButton({ save(item, "later") }) { Text(t("المشاهدة لاحقًا", "Watch later")) }
            }
        }
    )
}

/** قائمة فيديوهات مع التحديد وتنزيل المحدد بجودة واحدة. */
@Composable
private fun Picker(
    list: List<FeedItem>, folder: String, playlist: String = "",
    state: (FeedItem) -> String = { "" }, actions: @Composable (List<FeedItem>, () -> Unit) -> Unit = { _, _ -> }
) {
    var selected by remember { mutableStateOf(setOf<String>()) }
    var options by remember { mutableStateOf(false) }
    val chosen = list.filter { it.url in selected }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (chosen.isEmpty()) t("${list.size} فيديو", "${list.size} videos")
                else t("المحدد ${chosen.size} من ${list.size}", "${chosen.size} of ${list.size} selected"),
                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge
            )
            TextButton({ selected = list.map { it.url }.toSet() }) { Text(t("تحديد الكل", "Select all")) }
            if (chosen.isNotEmpty()) TextButton({ selected = emptySet() }) { Text(t("إلغاء", "Clear")) }
        }
        if (chosen.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ options = true }) { Text(t("تنزيل المحدد", "Download selected")) }
            actions(chosen) { selected = emptySet() }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.url }) { item ->
                ItemRow(item, state(item), folder) {
                    Checkbox(item.url in selected, { selected = if (it) selected + item.url else selected - item.url })
                }
            }
        }
    }
    if (options) {
        var quality by remember {
            mutableStateOf(defaultQualityKey(chosen.isNotEmpty() && chosen.all { Links.isShortLink(it.url) }, Repo.get("quality", "0"), Repo.get("qualityShorts", "")))
        }
        var extras by remember { mutableStateOf(defaultExtras()) }
        AlertDialog(
            onDismissRequest = { options = false },
            title = { Text(t("تنزيل ${chosen.size} فيديو", "Download ${chosen.size} videos")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Select(
                        t("الجودة (أو أقرب جودة أقل منها)", "Quality (or closest lower)"),
                        qualityKeys.map { it to qualityName(it) }, quality, Modifier.fillMaxWidth()
                    ) { quality = it }
                    ExtrasChecks(extras) { extras = it }
                }
            },
            confirmButton = {
                Button({
                    val items = chosen
                    val key = quality
                    val files = extras
                    options = false
                    selected = emptySet()
                    io { toast(Downloads.addAll(items, key, folder, playlist, files)) }
                }) { Text(t("بدء التنزيل", "Download")) }
            },
            dismissButton = { TextButton({ options = false }) { Text(t("إلغاء", "Cancel")) } }
        )
    }
}

@Composable
fun SourcesScreen() {
    Column(Modifier.fillMaxSize()) {
        val names = listOf(t("بحث", "Search"), t("القوائم", "Playlists"), t("القنوات", "Channels"), t("المحفوظات", "Saved"))
        Header(t("البحث", "Search"))
        TabRow(sourcesTab) {
            names.forEachIndexed { i, name -> Tab(sourcesTab == i, { sourcesTab = i }, text = { Text(name, maxLines = 1) }) }
        }
        when (sourcesTab) {
            0 -> SearchTab()
            1 -> SourceList(false)
            2 -> SourceList(true)
            else -> SavedTab()
        }
    }
}

private data class SourceRow(val url: String, val name: String, val image: String, val kind: String, val delete: suspend () -> Unit)

@Composable
private fun SourceList(channel: Boolean) {
    val context = LocalContext.current
    val channels by remember { Repo.sources.channels() }.collectAsState(emptyList())
    val playlists by remember { Repo.sources.playlists() }.collectAsState(emptyList())
    val rows = if (channel) channels.map { c -> SourceRow(c.url, c.name, c.image, c.kind) { Repo.sources.delete(c) } }
    else playlists.map { p -> SourceRow(p.url, p.name, p.image, p.kind) { Repo.sources.delete(p) } }
    val scope = rememberCoroutineScope()
    var url by remember(channel) { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SourceRow?>(null) }

    fun work(block: suspend () -> Unit) {
        loading = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(if (!Net.online(context)) t("لا يوجد اتصال بالإنترنت", "No internet connection") else Engine.reason(e))
            } finally {
                loading = false
            }
        }
    }

    Column {
        OutlinedTextField(
            url, { url = it }, Modifier.fillMaxWidth().padding(12.dp), singleLine = true,
            label = {
                Text(if (channel) t("رابط قناة يوتيوب أو خلاصة RSS", "YouTube channel or RSS link")
                else t("رابط قائمة يوتيوب أو M3U أو RSS", "YouTube playlist, M3U or RSS link"))
            },
            trailingIcon = {
                IconButton({
                    val link = Links.normalize(url)
                    if (link == null) toast(t("رابط غير صالح", "Invalid link"))
                    else work { Repo.addSource(link, channel); url = "" }
                }, enabled = !loading) { Icon(Icons.Default.Add, t("إضافة", "Add")) }
            }
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (rows.isNotEmpty()) TextButton({
            work {
                var found = 0
                rows.forEach { found += Repo.refreshSource(it.url, channel) }
                toast(t("الجديد: $found", "New: $found"))
            }
        }, enabled = !loading) { Text(t("التحقق من الجديد", "Check for new")) }
        if (rows.isEmpty()) Empty(t("لم تضف أي مصدر بعد", "No sources yet"))
        LazyColumn {
            items(rows, key = { it.url }) { row ->
                ListItem(
                    headlineContent = { Text(row.name) },
                    supportingContent = { Text(row.kind) },
                    leadingContent = {
                        if (channel && Avatars.version >= 0 && Avatars.file(row.name).exists()) ChannelAvatar(row.name, 52)
                        else Thumb(row.image, Modifier.size(52.dp))
                    },
                    trailingContent = { IconButton({ removing = row }) { Icon(Icons.Default.Delete, t("حذف", "Delete")) } },
                    modifier = Modifier.clickable { Nav.open(Screen.Source(row.url, row.name, channel)) }
                )
            }
        }
    }
    removing?.let { row ->
        Confirm(t("حذف المصدر ${row.name}؟", "Remove ${row.name}?"), { removing = null }) {
            io { row.delete(); Repo.sources.deleteItems(row.url) }
        }
    }
}

@Composable
fun SourceScreen(screen: Screen.Source) {
    val entities by remember(screen.url) { Repo.sources.items(screen.url) }.collectAsState(emptyList())
    val downloads by remember { Repo.downloads.rows() }.collectAsState(emptyList())
    val status = downloads.associate { it.d.url to it.d.status }
    val byUrl = entities.associateBy { it.url }
    val playlist = if (screen.channel) "" else screen.name
    val folder = if (screen.channel) "Download/{channel}" else "Download/{channel}/" + safeName(screen.name)

    Column(Modifier.fillMaxSize()) {
        Header(screen.name, back = true) {
            IconButton({
                io {
                    val found = Repo.refreshSource(screen.url, screen.channel)
                    toast(t("الجديد: $found", "New: $found"))
                }
            }) { Icon(Icons.Default.Refresh, t("تحديث", "Refresh")) }
            IconButton({ io { Repo.sources.markSeen(screen.url) } }) { Icon(Icons.Default.DoneAll, t("تعليم كمشاهد", "Mark seen")) }
        }
        Picker(
            entities.map { it.feed() }, folder, playlist,
            state = { item ->
                val entity = byUrl[item.url]
                listOfNotNull(
                    if (entity?.isNew == true) t("جديد", "New") else null,
                    if (entity?.review == true) t("في المراجعة", "In review") else null,
                    status[item.url]?.let { statusText(it) } ?: t("غير مضاف", "Not queued")
                ).joinToString(" • ")
            }
        ) { chosen, clear ->
            FilledTonalButton({
                val ids = chosen.mapNotNull { byUrl[it.url]?.id }
                clear()
                io { ids.forEach { Repo.sources.setReview(it, true) } }
            }, enabled = chosen.isNotEmpty()) { Text(t("للمراجعة", "Review")) }
        }
    }
}

/** فيديوهات قناة أو قائمة تشغيل قادمة من البحث أو من رابط. */
@Composable
fun RemoteScreen(screen: Screen.Remote) {
    val context = LocalContext.current
    var count by rememberSaveable { mutableIntStateOf(Repo.get("count", "20").toIntOrNull() ?: 20) }
    var data by remember { mutableStateOf<Pair<String, List<FeedItem>>?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(screen.url, count, attempt) {
        data = null
        error = ""
        try {
            data = withContext(Dispatchers.IO) { Engine.list(screen.url, count) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (!Net.online(context)) t("لا يوجد اتصال بالإنترنت", "No internet connection") else Engine.reason(e)
        }
    }
    val name = data?.first?.ifEmpty { null } ?: screen.title
    val folder = when {
        screen.term.isNotEmpty() -> "Search/" + safeName(screen.term)
        screen.playlist -> "Download/{channel}/" + safeName(name)
        else -> "Download/{channel}"
    }
    Column(Modifier.fillMaxSize()) {
        Header(name, back = true) {
            IconButton({ attempt++ }) { Icon(Icons.Default.Refresh, t("تحديث", "Refresh")) }
        }
        Text(t("عدد الفيديوهات", "Number of videos"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        Chips(listOf(10, 20, 50, 100, 200).map { it to "$it" } + (0 to t("الكل", "All")), count) { count = it }
        val loaded = data
        if (error.isNotEmpty()) Empty(error)
        else if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (loaded.second.isEmpty()) Empty(t("لا توجد فيديوهات", "No videos"))
        else Picker(loaded.second, folder, if (screen.playlist) name else "")
    }
}

private object SearchState {
    var query by mutableStateOf("")
    var term by mutableStateOf("")
    var type by mutableStateOf("video")
    var shownType by mutableStateOf("video")
    var results by mutableStateOf(emptyList<FeedItem>())
    var loading by mutableStateOf(false)
    var message by mutableStateOf("")
    @Volatile private var latest = 0

    /** بحث جديد يلغي أثر السابق حتى لو لم ينتهِ بعد. */
    fun search() {
        val text = query.trim()
        if (text.isEmpty()) return
        val kind = type
        val count = Repo.get("count", "20").toIntOrNull() ?: 20
        val mine = ++latest
        loading = true
        message = ""
        results = emptyList()
        Recents.addSearch(text)
        Repo.scope.launch {
            try {
                val found = Fast.search(text, kind, count)
                if (mine != latest) return@launch
                term = text
                shownType = kind
                results = found
                if (found.isEmpty()) message = t("لا توجد نتائج", "No results")
            } catch (e: Exception) {
                if (mine != latest) return@launch
                message = if (!Net.online(Repo.app)) t("لا يوجد اتصال بالإنترنت", "No internet connection") else Engine.reason(e)
                Repo.log("search: ${e.message}")
            } finally {
                if (mine == latest) loading = false
            }
        }
    }
}

/** يفتح تبويب البحث وينفذ البحث عن الفيديوهات. */
fun searchFor(word: String) {
    sourcesTab = 0
    SearchState.query = word
    SearchState.type = "video"
    Nav.select(1)
    SearchState.search()
}

@Composable
private fun SearchTab() {
    val settings by Repo.settings.collectAsState()
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    fun go() {
        focus.clearFocus()
        SearchState.search()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(t("بحث", "Search"), Icons.Default.Search, color = colors.secondary) { go() }
            Spacer(Modifier.width(8.dp))
            Field(
                SearchState.query, { SearchState.query = it }, t("فيديو أو قناة أو قائمة...", "Video, channel or playlist..."),
                Icons.Default.Search, Modifier.weight(1f), onSearch = { go() }
            )
        }
        Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Chips(
                    listOf("video" to t("فيديوهات", "Videos"), "channel" to t("قنوات", "Channels"), "playlist" to t("قوائم", "Playlists")),
                    SearchState.type
                ) {
                    SearchState.type = it
                    if (SearchState.query.isNotBlank()) go()
                }
            }
            Select(
                t("العدد", "Count"), listOf("10", "20", "30", "50").map { it to it }, settings["count"] ?: "20", Modifier.width(84.dp)
            ) { io { Repo.set("count", it) } }
        }
        if (SearchState.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp), color = colors.secondary)
        val results = SearchState.results
        if (results.isEmpty()) {
            Column(Modifier.padding(12.dp)) {
                if (SearchState.message.isNotEmpty()) Empty(SearchState.message)
                if (!SearchState.loading) RecentSearches { SearchState.query = it; go() }
                if (!SearchState.loading && SearchState.message.isEmpty()) Empty(
                    t("ابحث عن أي فيديو أو قناة أو قائمة تشغيل", "Search for any video, channel or playlist")
                )
            }
        } else if (SearchState.shownType == "video") {
            Picker(results, "Search/" + safeName(SearchState.term))
        } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it.url }) { item ->
                val playlist = SearchState.shownType == "playlist"
                Panel(Modifier.fillMaxWidth(), padding = 8, onClick = {
                    val url = if (playlist) item.url else Links.channelVideos(item.url)
                    Nav.open(Screen.Remote(url, item.title, SearchState.term, playlist))
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (playlist) DurationThumb(item.thumbnail, 0L, Modifier.size(124.dp, 72.dp), item.published)
                        else Thumb(item.thumbnail, Modifier.size(64.dp).clip(CircleShape))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                            Text(
                                if (playlist) item.channel.ifEmpty { t("قائمة تشغيل", "Playlist") }
                                else item.published.ifEmpty { t("قناة", "Channel") },
                                maxLines = 2, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                            )
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedTab() {
    var list by remember { mutableStateOf("fav") }
    val favorites by remember(list) { Repo.library.favorites(list) }.collectAsState(emptyList())
    val review by remember { Repo.sources.review() }.collectAsState(emptyList())
    Column {
        Chips(
            listOf("fav" to t("المفضلة", "Favorites"), "later" to t("المشاهدة لاحقًا", "Watch later"), "review" to t("قائمة المراجعة", "Review list")),
            list
        ) { list = it }
        if (list == "review") {
            if (review.isEmpty()) Empty(t("قائمة المراجعة فارغة", "Nothing to review"))
            LazyColumn {
                items(review, key = { it.id }) { item ->
                    ItemRow(item.feed(), trailing = {
                        IconButton({ io { Repo.sources.setReview(item.id, false) } }) { Icon(Icons.Default.Close, t("إزالة", "Remove")) }
                    })
                }
            }
        } else {
            if (favorites.isEmpty()) Empty(t("القائمة فارغة", "List is empty"))
            LazyColumn {
                items(favorites, key = { it.ref }) { f ->
                    val remove: @Composable () -> Unit = {
                        IconButton({ io { Repo.library.removeFavorite(f.ref, f.list) } }) { Icon(Icons.Default.Close, t("إزالة", "Remove")) }
                    }
                    if (f.ref.startsWith("http")) ItemRow(FeedItem(f.ref, f.title, f.channel, f.thumbnail), trailing = remove)
                    else ListItem(
                        headlineContent = { Text(f.title) },
                        supportingContent = { Text(t("ملف محلي", "Local file")) },
                        leadingContent = { Thumb(f.thumbnail, Modifier.size(70.dp, 44.dp)) },
                        trailingContent = remove,
                        modifier = Modifier.clickable {
                            io {
                                val video = Repo.library.all().firstOrNull { it.uri == f.ref }
                                if (video != null) openVideo(video) else toast(t("الملف غير موجود", "File not found"))
                            }
                        }
                    )
                }
            }
        }
    }
}
