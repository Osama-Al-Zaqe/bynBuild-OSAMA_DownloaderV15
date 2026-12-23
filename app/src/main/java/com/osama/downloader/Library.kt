package com.osama.downloader

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.sqlite.db.SimpleSQLiteQuery
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private object Filters {
    var search by mutableStateOf("")
    /** all أو video أو audio أو channel */
    var tab by mutableStateOf("all")
    var channel by mutableStateOf("")
    var playlist by mutableStateOf("")
    /** قائمة المستخدم المفتوحة (0 = لا شيء) */
    var userList by mutableLongStateOf(0L)
}

fun sortLabelFor(key: String) = when (key) {
    "added_desc" -> t("الأحدث إضافة", "Newest added")
    "added_asc" -> t("الأقدم إضافة", "Oldest added")
    "watched_desc" -> t("آخر ما شاهدته", "Recently watched")
    "plays_desc" -> t("الأكثر تشغيلًا عندي", "Most played by me")
    "views_desc" -> t("الأكثر مشاهدة على يوتيوب", "Most viewed on YouTube")
    "pub_desc" -> t("الأحدث نشرًا", "Newest published")
    "pub_asc" -> t("الأقدم نشرًا", "Oldest published")
    "title" -> t("الاسم", "Title")
    "dur_desc" -> t("الأطول مدة", "Longest")
    "dur_asc" -> t("الأقصر مدة", "Shortest")
    "size_desc" -> t("الأكبر حجمًا", "Largest")
    "size_asc" -> t("الأصغر حجمًا", "Smallest")
    else -> key
}

fun isShortVideo(v: VideoEntity) = isShort(v.width, v.height, v.durationMs)

/**
 * يفتح فيديو: الشورتس في شاشة التقليب العمودي، والباقي في صفحة المشاهدة،
 * وقائمة التشغيل هي الفيديوهات المقترحة (فيديوهات نفس القناة أولًا).
 */
suspend fun openVideo(video: VideoEntity, queue: List<VideoEntity> = listOf(video)) {
    if (isShortVideo(video)) {
        val ids = Repo.library.shorts().first().map { it.id }
        withContext(Dispatchers.Main) {
            Watch.close()
            Nav.open(Screen.Shorts(ids, ids.indexOf(video.id).coerceAtLeast(0)))
        }
    } else {
        val ordered = orderByChannel(queue.filter { !isShortVideo(it) }, video) { it.channel }
        withContext(Dispatchers.Main) { Watch.open(ordered.map { it.id }) }
    }
}

/** يفتح صفحة القناة في المكتبة (من المشغّل أو من أي مكان)، والمشغّل يتصغر ويكمل. */
fun openChannelInLibrary(name: String) {
    if (name.isBlank()) return
    Filters.tab = "channel"
    Filters.channel = name
    Filters.playlist = ""
    Filters.search = ""
    Watch.minimizeIfOpen()
    Nav.select(3)
}

fun fmtDate(time: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(time))

private const val SHORT_SQL = "(v.width > 0 AND v.height >= v.width AND v.durationMs BETWEEN 1 AND 183000)"

private fun buildQuery(hidePlaylists: Boolean, sortKey: String): Pair<String, List<Any>> {
    val sql = StringBuilder("SELECT v.* FROM videos v WHERE 1=1")
    val args = mutableListOf<Any>()
    if (Filters.search.isNotBlank()) {
        sql.append(" AND (v.title LIKE ? OR v.channel LIKE ?)")
        repeat(2) { args += "%${Filters.search.trim()}%" }
    }
    if (Filters.channel.isNotEmpty()) { sql.append(" AND v.channel = ?"); args += Filters.channel }
    if (Filters.playlist.isNotEmpty()) { sql.append(" AND v.playlist = ?"); args += Filters.playlist }
    // قوائم التشغيل تظهر كبطاقات، فلا تُسكب فيديوهاتها في القائمة الرئيسية
    if (hidePlaylists) sql.append(" AND v.playlist = ''")
    // المفضل والقوائم تعرض كل ما فيها حتى الشورتس؛ أما غيرهما فالشورتس في شريطها الأفقي
    val everything = Filters.tab == "fav" || Filters.userList != 0L
    if (!everything) sql.append(" AND NOT $SHORT_SQL")
    if (Filters.tab == "fav") sql.append(" AND v.uri IN (SELECT ref FROM favorites WHERE list = 'fav')")
    if (Filters.userList != 0L) { sql.append(" AND v.uri IN (SELECT ref FROM user_list_items WHERE listId = ?)"); args += Filters.userList }
    if (Filters.tab == "video") sql.append(" AND v.width > 0")
    if (Filters.tab == "audio") sql.append(" AND v.width = 0")
    sql.append(" ORDER BY ${sortSql(sortKey)}")
    return sql.toString() to args
}

private fun sqlite(q: Pair<String, List<Any>>) = SimpleSQLiteQuery(q.first, q.second.toTypedArray())

@Composable
fun LibraryScreen() {
    val settings by Repo.settings.collectAsState()
    val mode = settings["libView"] ?: if (settings["grid"] == "0") "list" else "grid"
    val positions by remember { Repo.library.histories() }.collectAsState(emptyList())
    val watch = remember(positions) { positions.associateBy { it.uri } }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var dialog by remember { mutableStateOf("") }
    var moving by remember { mutableStateOf<List<VideoEntity>?>(null) }
    var receiving by remember { mutableStateOf(false) }
    val pickers = rememberFolderPickers()
    val libraryCount by remember { Repo.library.count() }.collectAsState(-1)
    val selecting = selected.isNotEmpty()
    BackHandler(selecting) { selected = emptySet() }
    fun toggle(id: Long) { selected = if (id in selected) selected - id else selected + id }
    val channels by remember { Repo.library.channelNames() }.collectAsState(emptyList())
    val playlists by remember { Repo.library.playlistNames() }.collectAsState(emptyList())
    val playlistStats by remember { Repo.library.playlistStats() }.collectAsState(emptyList())
    val userLists by remember { Repo.library.listStats() }.collectAsState(emptyList())
    var listDialog by remember { mutableStateOf("") }
    var addingToList by remember { mutableStateOf<List<VideoEntity>?>(null) }
    val sortKey = sortKeyOrDefault(settings["libSort"] ?: "added_desc")
    val favorites by remember { Repo.library.favorites("fav") }.collectAsState(emptyList())
    val favoriteRefs = favorites.map { it.ref }.toSet()
    val stats by remember { Repo.library.channelStats() }.collectAsState(emptyList())
    val allShorts by remember { Repo.library.shorts() }.collectAsState(emptyList())
    var sharing by remember { mutableStateOf<Pair<List<VideoEntity>, String>?>(null) }
    val inside = Filters.channel.isNotEmpty() || Filters.playlist.isNotEmpty() || Filters.userList != 0L
    val openList = userLists.firstOrNull { it.id == Filters.userList }
    val channelsMode = Filters.tab == "channel" && !inside
    val listsMode = Filters.tab == "lists" && Filters.userList == 0L
    val needleText = Filters.search.trim()
    val groupPlaylists = (settings["playlistMode"] ?: "group") == "group" && !inside && needleText.isEmpty() && Filters.tab != "channel"
    val shorts = if (Filters.tab == "audio" || Filters.tab == "fav" || Filters.tab == "lists" || channelsMode) emptyList() else allShorts.filter {
        (!groupPlaylists || it.playlist.isEmpty()) &&
            (Filters.channel.isEmpty() || it.channel == Filters.channel) &&
            (Filters.playlist.isEmpty() || it.playlist == Filters.playlist) &&
            (needleText.isEmpty() || it.title.contains(needleText, true) || it.channel.contains(needleText, true))
    }
    BackHandler(inside && !selecting) {
        Filters.channel = ""
        Filters.playlist = ""
        Filters.userList = 0L
    }
    // أغلفة ناقصة بعد الاسترداد أو إعادة التثبيت
    LaunchedEffect(Unit) {
        val fixed = Storage.repairCovers()
        if (fixed > 0) toast(t("تم استرجاع $fixed غلاف", "Restored $fixed covers"))
    }
    // صور القنوات والأغلفة الناقصة تُجلب تلقائيًا عند وجود إنترنت (إعداد «جلب الصور تلقائيًا»)
    LaunchedEffect(channels, libraryCount) {
        if (Repo.flag("autoArt", true)) AutoArt.run()
    }
    var previewing by remember { mutableStateOf<VideoEntity?>(null) }
    val previewOn = (settings["coverPreview"] ?: "1") == "1"
    val twoFinger = (settings["twoFingerSelect"] ?: "1") == "1"
    val scope = rememberCoroutineScope()
    val query = buildQuery(groupPlaylists, sortKey)
    val flow = remember(query) {
        Pager(PagingConfig(pageSize = 40)) { Repo.library.paged(sqlite(query)) }.flow.cachedIn(scope)
    }
    val videos = flow.collectAsLazyPagingItems()
    val gridState = rememberLazyGridState()
    val shortsState = rememberLazyListState()
    val playlistsState = rememberLazyListState()
    TapGuardOn(gridState)
    TapGuardOn(shortsState)
    TapGuardOn(playlistsState)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            toast(t("جارٍ الاستيراد…", "Importing…"))
            io { Storage.import(uris) }
        }
    }
    fun pick(v: VideoEntity) = Pick(selecting, v.id in selected) { toggle(v.id) }
    fun play(video: VideoEntity) = io { openVideo(video, Repo.library.list(sqlite(query))) }

    Column(Modifier.fillMaxSize()) {
        if (selecting) Header("${selected.size} " + t("محدد", "selected")) {
            IconButton({ selected = emptySet() }) { Icon(Icons.Default.Close, t("إلغاء التحديد", "Clear selection")) }
            IconButton({
                selected = (0 until videos.itemCount).mapNotNull { videos.peek(it)?.id }.toSet() + shorts.map { it.id }
            }) { Icon(Icons.Default.SelectAll, t("تحديد الكل", "Select all")) }
            IconButton({
                io { sharing = selected.mapNotNull { Repo.library.byId(it) } to "selection" }
            }) { Icon(Icons.Default.Share, t("مشاركة", "Share")) }
            IconButton({ io { addingToList = selected.mapNotNull { Repo.library.byId(it) } } }) {
                Icon(Icons.Default.PlaylistAdd, t("إضافة إلى قائمة", "Add to list"))
            }
            IconButton({ io { moving = selected.mapNotNull { Repo.library.byId(it) } } }) {
                Icon(Icons.Default.Folder, t("نقل", "Move"))
            }
            IconButton({ dialog = "delete" }) { Icon(Icons.Default.Delete, t("حذف", "Delete")) }
        } else Header(t("المكتبة", "Library")) {
            IconButton({ picker.launch(arrayOf("video/*", "audio/*", "application/zip")) }) { Icon(Icons.Default.FileUpload, t("استيراد", "Import")) }
            Menu(
                LIB_SORTS.map { key ->
                    ((if (key == sortKey) "✓ " else "") + sortLabelFor(key)) to { io { Repo.set("libSort", key) }; Unit }
                },
                Icons.AutoMirrored.Filled.Sort
            )
            Menu(
                listOf(
                    t("استقبال من جهاز آخر", "Receive from another device") to { receiving = true },
                    t("استرجاع المكتبة من مجلد YouTube", "Restore library from YouTube folder") to pickers.restore,
                    t("إضافة مجلد من الخارج", "Add an outside folder") to pickers.addFolder,
                    t("مشاركة المكتبة كاملة", "Share whole library") to { io { sharing = Repo.library.all().sortedBy { it.channel } to "library" }; Unit },
                    t("إعادة بناء الأغلفة", "Rebuild covers") to {
                        toast(t("جارٍ البحث عن الأغلفة…", "Looking for covers…"))
                        io {
                            val fixed = Storage.repairCovers(force = true)
                            toast(if (fixed > 0) t("تم استرجاع $fixed غلاف", "Restored $fixed covers") else t("لا توجد أغلفة ناقصة يمكن استرجاعها", "No missing covers could be restored"))
                        }
                        Unit
                    }
                ),
                Icons.Default.MoreVert
            )
            IconButton({
                val next = when (mode) { "grid" -> "list"; "list" -> "compact"; "compact" -> "tiles"; else -> "grid" }
                io { Repo.set("libView", next) }
            }) {
                Icon(
                    when (mode) {
                        "grid" -> Icons.Default.ViewAgenda
                        "list" -> Icons.Default.ViewList
                        "compact" -> Icons.Default.ViewHeadline
                        else -> Icons.Default.ViewModule
                    },
                    t("تغيير شكل العرض", "Change view")
                )
            }
        }
        OutlinedTextField(
            Filters.search, { Filters.search = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true,
            placeholder = {
                Text(if (channelsMode) t("ابحث عن قناة أو قائمة", "Search channels or playlists") else t("بحث بالعنوان أو القناة", "Search title or channel"))
            }, leadingIcon = { Icon(Icons.Default.Search, null) }
        )
        Chips(
            listOf(
                "all" to t("الكل", "All"), "video" to t("فيديوهات", "Videos"),
                "audio" to t("الصوت", "Audio"), "fav" to t("المفضل", "Favorites"),
                "lists" to t("قوائمي", "My lists"), "channel" to t("القنوات", "Channels")
            ),
            Filters.tab
        ) {
            Filters.tab = it
            Filters.channel = ""
            Filters.playlist = ""
            Filters.userList = 0L
        }
        if (openList != null) ListHeader(
            openList, { Filters.userList = 0L }, { listDialog = "edit" }, { listDialog = "delete" },
            { io { sharing = Repo.library.list(sqlite(query)) to openList.name } }
        )
        if (Filters.channel.isNotEmpty()) CollectionHeader(
            Filters.channel, stats.firstOrNull { it.channel == Filters.channel }?.let { it.total to it.bytes }, false,
            { Filters.channel = "" },
            { io { sharing = Repo.library.byChannel(Filters.channel) to Filters.channel } }
        )
        if (Filters.playlist.isNotEmpty()) CollectionHeader(
            Filters.playlist, playlistStats.firstOrNull { it.name == Filters.playlist }?.let { it.total to it.bytes }, true,
            { Filters.playlist = "" },
            { io { sharing = Repo.library.all().filter { it.playlist == Filters.playlist } to Filters.playlist } }
        )
        if (channelsMode) {
            val needle = Filters.search.trim()
            ChannelsAndPlaylists(
                stats.filter { it.channel.contains(needle, ignoreCase = true) },
                playlistStats.filter { it.name.contains(needle, ignoreCase = true) },
                { Filters.channel = it; Filters.search = "" },
                { Filters.playlist = it; Filters.search = "" }
            )
        } else if (listsMode) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(170.dp), contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(count = userLists.size, key = { "l:" + userLists[it].id }) { i ->
                    val stat = userLists[i]
                    UserListCard(stat, Modifier.fillMaxWidth()) { Filters.userList = stat.id; Filters.search = "" }
                }
                item { NewListCard(Modifier.fillMaxWidth()) { listDialog = "new" } }
            }
        } else {
            val playlistCards = if (groupPlaylists && Filters.tab != "audio") playlistStats else emptyList()
            val listCards = if (groupPlaylists && Filters.tab == "all" && Repo.flag("showListsRow", true)) userLists else emptyList()
            if (libraryCount == 0) RestoreHint(pickers)
            else if (videos.itemCount == 0 && shorts.isEmpty() && playlistCards.isEmpty() && listCards.isEmpty()) Empty(
                when {
                    Filters.tab == "fav" -> t("لا يوجد شيء في المفضل بعد. من قائمة ⋮ على أي فيديو اختر «إضافة للمفضلة».", "Nothing in favorites yet. Use ⋮ on any video and choose “Favorite”.")
                    Filters.userList != 0L -> t("القائمة فارغة. أضف فيديوهات من قائمة ⋮ أو من التحديد.", "This list is empty. Add videos from ⋮ or from selection.")
                    else -> t("لا توجد نتائج", "Nothing here")
                }
            )
            LazyVerticalGrid(
                state = gridState,
                modifier = Modifier.twoFingerSelect(twoFinger, gridState) { id -> if (id !in selected) { selected = selected + id } },
                columns = GridCells.Adaptive(when (mode) { "grid" -> 300.dp; "tiles" -> 170.dp; else -> 360.dp }),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (listCards.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(t("قوائمي", "My lists") + " (${listCards.size})", Icons.Default.Bookmarks, MaterialTheme.colorScheme.primary)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowItems(listCards, key = { it.id }) { stat ->
                                UserListCard(stat, Modifier.width(170.dp)) { Filters.userList = stat.id; Filters.search = "" }
                            }
                        }
                    }
                }
                if (playlistCards.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(t("قوائم التشغيل", "Playlists") + " (${playlistCards.size})", Icons.Default.PlaylistPlay, MaterialTheme.colorScheme.primary)
                        LazyRow(state = playlistsState, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowItems(playlistCards, key = { it.name }) { stat ->
                                PlaylistCard(stat, Modifier.width(170.dp)) {
                                    Filters.playlist = stat.name
                                    Filters.search = ""
                                }
                            }
                        }
                    }
                }
                if (shorts.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(t("شورتس", "Shorts") + " (${shorts.size})", Icons.Default.Bolt, MaterialTheme.colorScheme.error)
                        LazyRow(state = shortsState, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems(shorts, key = { it.id }) { v ->
                                ShortCard(v, Modifier.width(120.dp), pick(v), watchOf(v, watch), if (previewOn) ({ previewing = v }) else null, { addingToList = listOf(v) }) { io { openVideo(v) } }
                            }
                        }
                    }
                }
                items(count = videos.itemCount, key = videos.itemKey { it.id }) { i ->
                    val v = videos[i] ?: return@items
                    VideoCard(
                        v, mode, v.uri in favoriteRefs, playlists, pick(v), watchOf(v, watch),
                        if (previewOn && v.width > 0) ({ previewing = v }) else null, Filters.userList, { addingToList = listOf(v) }
                    ) { play(v) }
                }
            }
        }
    }
    previewing?.let { video ->
        CoverPreview(video, onPlay = { previewing = null; play(video) }, onClose = { previewing = null })
    }
    sharing?.let { (list, label) -> ShareDialog(list, if (label == "selection") "Selection" else label) { sharing = null; if (label == "selection") selected = emptySet() } }
    if (receiving) ReceiveDialog { receiving = false }
    when (listDialog) {
        "new" -> ListEditDialog(null, { listDialog = "" })
        "edit" -> openList?.let { ListEditDialog(it, { listDialog = "" }) }
        "delete" -> openList?.let {
            Confirm(t("حذف القائمة «${it.name}»؟ الفيديوهات نفسها تبقى في المكتبة.", "Delete list “${it.name}”? The videos stay in the library."), { listDialog = "" }) {
                Filters.userList = 0L
                io { UserLists.delete(it.id) }
            }
        }
    }
    addingToList?.let { list -> AddToListDialog(list, userLists) { addingToList = null; selected = emptySet() } }
    SelectionDialogs(
        selected.size, dialog, { dialog = "" },
        {
            val ids = selected
            selected = emptySet()
            io {
                var failed = 0
                ids.forEach { id ->
                    val v = Repo.library.byId(id) ?: return@forEach
                    try {
                        Storage.remove(v)
                    } catch (e: Exception) {
                        failed++
                        Repo.log("delete: ${e.message}")
                    }
                }
                if (failed > 0) toast(t("تعذر حذف $failed ملف", "Could not delete $failed files"))
            }
        },
        moving, playlists
    ) { moved ->
        moving = null
        if (moved) selected = emptySet()
    }
}


/** المكتبة فارغة: أسهل طريق لاسترجاع الفيديوهات الموجودة في المجلد (بعد إعادة التثبيت مثلًا). */
@Composable
private fun RestoreHint(pickers: FolderPickers) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Default.VideoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(t("المكتبة فارغة", "The library is empty"), style = MaterialTheme.typography.titleMedium)
        Text(
            t(
                "لديك فيديوهات قديمة في مجلد YouTube؟ اختر المجلد وسأعيدها بأغلفتها وقنواتها وأوصافها بلا تكرار.",
                "Have older videos in the YouTube folder? Pick it and I will bring them back with covers, channels and descriptions, without duplicates."
            ),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium
        )
        Button(pickers.restore) { Text(t("استرجاع من مجلد YouTube", "Restore from YouTube folder")) }
        OutlinedButton(pickers.addFolder) { Text(t("إضافة مجلد من الخارج", "Add an outside folder")) }
    }
}

@Composable
private fun SelectionDialogs(
    count: Int, dialog: String, close: () -> Unit, onDelete: () -> Unit, moving: List<VideoEntity>?, playlists: List<String>,
    closeMove: (Boolean) -> Unit
) {
    if (dialog == "delete") Confirm(
        t("حذف $count ملف نهائيًا؟", "Delete $count files permanently?"), close, onDelete
    )
    moving?.let { MoveDialog(it, playlists, closeMove) }
}

/** شبكة القنوات ثم قوائم التشغيل: الضغط على أي بطاقة يفتح فيديوهاتها كلها في مكان واحد. */
/** بطاقة قائمة تشغيل: صورتها واسمها وعدد ملفاتها؛ الضغط عليها يعرض فيديوهاتها. */
@Composable
private fun PlaylistCard(stat: PlaylistStat, modifier: Modifier, onClick: () -> Unit) {
    ElevatedCard(modifier.pressFx(12.dp).clickable { if (TapGuard.ok()) onClick() }) {
        Column(Modifier.fillMaxWidth()) {
            Box {
                Thumb(stat.thumb.orEmpty(), Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.PlaylistPlay, null, Modifier.size(14.dp), tint = Color.White)
                    Text("${stat.total}", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                stat.name, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun ChannelsAndPlaylists(
    channels: List<ChannelStat>, playlists: List<PlaylistStat>, onChannel: (String) -> Unit, onPlaylist: (String) -> Unit
) {
    if (channels.isEmpty() && playlists.isEmpty()) {
        Empty(t("لا توجد قنوات أو قوائم مطابقة", "No matching channels or playlists"))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (channels.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            SectionTitle(t("القنوات", "Channels"), Icons.Default.Person, MaterialTheme.colorScheme.primary)
        }
        items(count = channels.size, key = { "c:" + channels[it].channel }) { i ->
            val stat = channels[i]
            ElevatedCard(Modifier.fillMaxWidth().pressFx(12.dp).clickable { if (TapGuard.ok()) onChannel(stat.channel) }) {
                Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ChannelAvatar(stat.channel, 72)
                    Text(
                        stat.channel, Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "${stat.total} " + t("ملف", "files") + " • " + fmtBytes(stat.bytes),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
        if (playlists.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            SectionTitle(t("قوائم التشغيل", "Playlists"), Icons.Default.PlaylistPlay, MaterialTheme.colorScheme.primary)
        }
        items(count = playlists.size, key = { "p:" + playlists[it].name }) { i ->
            val stat = playlists[i]
            ElevatedCard(Modifier.fillMaxWidth().pressFx(12.dp).clickable { if (TapGuard.ok()) onPlaylist(stat.name) }) {
                Column(Modifier.fillMaxWidth()) {
                    Box {
                        Thumb(stat.thumb.orEmpty(), Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        Text(
                            "${stat.total}",
                            Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.White, style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Text(
                        stat.name, Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "${stat.total} " + t("ملف", "files") + " • " + fmtBytes(stat.bytes),
                        Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}

/** رأس صفحة القناة أو القائمة: رجوع، الصورة والاسم، والمشاركة. */
@Composable
private fun CollectionHeader(name: String, stat: Pair<Int, Long>?, playlist: Boolean, onBack: () -> Unit, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
        if (playlist) Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center
        ) { Icon(Icons.Default.PlaylistPlay, null) } else ChannelAvatar(name, 44)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (stat != null) Text(
                "${stat.first} " + t("ملف", "files") + " • " + fmtBytes(stat.second),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
            )
        }
        IconButton(onShare) { Icon(Icons.Default.Share, t("مشاركة", "Share")) }
    }
}

/** رأس قائمة المستخدم المفتوحة: رجوع، الاسم وعدد الفيديوهات، تعديل، حذف، مشاركة. */
@Composable
private fun ListHeader(list: UserListStat, onBack: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
        Thumb(list.cover.ifEmpty { list.firstThumb.orEmpty() }, Modifier.size(64.dp, 36.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text("${list.total} " + t("فيديو", "videos"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        IconButton(onShare) { Icon(Icons.Default.Share, t("مشاركة", "Share")) }
        Menu(listOf(t("تعديل الاسم والغلاف", "Edit name and cover") to onEdit, t("حذف القائمة", "Delete list") to onDelete))
    }
}

/** صور القنوات في صف دائري مثل يوتيوب. */
@Composable
private fun ChannelStrip(channels: List<String>, selected: String, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        rowItems(listOf("") + channels, key = { it }) { name ->
            Column(Modifier.width(72.dp).clickable { onSelect(name) }, horizontalAlignment = Alignment.CenterHorizontally) {
                val ring = Modifier.border(2.dp, if (name == selected) colors.primary else Color.Transparent, CircleShape).padding(4.dp)
                if (name.isEmpty()) Box(ring.size(56.dp).background(colors.surfaceVariant, CircleShape), Alignment.Center) {
                    Icon(Icons.Default.Apps, null)
                } else ChannelAvatar(name, 56, ring)
                Text(
                    name.ifEmpty { t("الكل", "All") }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = if (name == selected) colors.primary else colors.onSurface
                )
            }
        }
    }
}

/** حالة التحديد المتعدد لبطاقة واحدة. */
private class Pick(val selecting: Boolean, val selected: Boolean, val toggle: () -> Unit)

private fun watchOf(v: VideoEntity, watch: Map<String, WatchHistoryEntity>): Float {
    val h = watch[v.uri] ?: return 0f
    return watchFraction(h.positionMs, if (h.durationMs > 0) h.durationMs else v.durationMs)
}

/** شريط أحمر رفيع أسفل الغلاف يوضح مكان التوقف، وعلامة عند اكتمال المشاهدة. */
@Composable
private fun BoxScope.WatchBar(fraction: Float) {
    if (fraction < 0.02f) return
    if (fraction >= WATCHED_FROM) Text(
        t("تمت المشاهدة", "Watched"),
        Modifier.align(Alignment.TopStart).padding(6.dp).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = Color.White, style = MaterialTheme.typography.labelSmall
    ) else LinearProgressIndicator(
        progress = { fraction }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
        color = MaterialTheme.colorScheme.error, trackColor = Color.Black.copy(alpha = 0.45f), drawStopIndicator = {}
    )
}

@Composable
private fun BoxScope.SelectMark(pick: Pick) {
    if (!pick.selecting) return
    Icon(
        if (pick.selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null,
        Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape),
        tint = if (pick.selected) MaterialTheme.colorScheme.primary else Color.White
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortCard(v: VideoEntity, modifier: Modifier, pick: Pick, watched: Float, onPreview: (() -> Unit)?, addToList: () -> Unit, play: () -> Unit) {
    var delete by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    val ring = if (pick.selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier
    Box(
        modifier.aspectRatio(9f / 16f).pressFx(14.dp).clip(RoundedCornerShape(14.dp)).then(ring)
            .combinedClickable(
                onClick = { if (pick.selecting) pick.toggle() else if (TapGuard.ok()) play() },
                onLongClick = { if (onPreview != null && !pick.selecting) onPreview() else pick.toggle() }
            )
    ) {
        Thumb(v.thumbnail, Modifier.matchParentSize())
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(6.dp)
        ) {
            Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White, style = MaterialTheme.typography.labelMedium)
            Text(fmtTime(v.durationMs / 1000), color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
        WatchBar(watched)
        SelectMark(pick)
        if (!pick.selecting) Box(Modifier.align(Alignment.TopEnd).background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Menu(
                    listOf(
                        t("إضافة أو إزالة من المفضلة", "Toggle favorite") to
                            { io { Repo.toggleFavorite(v.uri, "fav", v.title, v.channel, v.thumbnail) }; Unit },
                        t("إضافة إلى قائمة", "Add to list") to addToList,
                        t("مشاركة", "Share") to { share = true },
                        t("تحديد", "Select") to pick.toggle,
                        t("حذف", "Delete") to { delete = true }
                    )
                )
            }
        }
    }
    if (delete) Confirm(t("حذف الملف نهائيًا؟\n", "Delete file permanently?\n") + v.title, { delete = false }) { io { Storage.remove(v) } }
    if (share) ShareDialog(listOf(v), v.title) { share = false }
}

/** أدوات الملف: قص، استخراج الصوت، تحويل MP3، حفظ في المعرض. */
@Composable
private fun ToolsDialog(v: VideoEntity, close: () -> Unit, cut: () -> Unit, audio: () -> Unit) {
    val options = mutableListOf("cut" to t("قص جزء من الفيديو", "Cut part of the video"))
    if (audioAvailable(v)) options += "audio" to t("استخراج الصوت", "Extract audio")
    if (Build.VERSION.SDK_INT >= 29) options += "gallery" to t("حفظ في معرض الجهاز", "Save to gallery")
    ChoiceDialog(t("أدوات", "Tools"), options, "", close) { key ->
        when (key) {
            "cut" -> cut()
            "audio" -> audio()
            else -> io { Storage.exportToGallery(v) }
        }
    }
}

/** نقل فيديو أو أكثر إلى مجلد أو قائمة تشغيل. */
@Composable
private fun MoveDialog(videos: List<VideoEntity>, playlists: List<String>, close: (Boolean) -> Unit) {
    var newList by remember { mutableStateOf(false) }
    fun go(folder: List<String>, playlist: String?) {
        close(true)
        io { videos.forEach { Storage.move(it, folder, playlist ?: it.playlist) } }
    }
    if (newList) Input(t("اسم القائمة", "Playlist name"), "", { close(false) }) { name ->
        close(true)
        io { videos.forEach { Storage.move(it, listOf("Download", "Playlists", safeName(name)), name) } }
    } else AlertDialog(
        onDismissRequest = { close(false) },
        confirmButton = { TextButton({ close(false) }) { Text(t("إلغاء", "Cancel")) } },
        title = { Text(t("نقل إلى", "Move to") + if (videos.size > 1) " (${videos.size})" else "") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton({ go(listOf("Unsorted"), "") }) { Text("Unsorted") }
                TextButton({ go(listOf("Favorites"), "") }) { Text("Favorites") }
                val channel = videos.map { it.channel }.distinct().singleOrNull().orEmpty()
                if (channel.isNotEmpty()) TextButton({ go(Storage.folderFor(channel, ""), "") }) { Text(channel) }
                playlists.forEach { p -> TextButton({ go(listOf("Download", "Playlists", safeName(p)), p) }) { Text("▶ $p") } }
                TextButton({ newList = true }) { Text(t("+ قائمة تشغيل جديدة", "+ New playlist")) }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoCard(
    v: VideoEntity, mode: String, favorite: Boolean, playlists: List<String>, pick: Pick, watched: Float,
    onPreview: (() -> Unit)?, userListId: Long, addToList: () -> Unit, play: () -> Unit
) {
    var dialog by remember { mutableStateOf("") }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val coverFirst = thumbFirst(Repo.get("thumbSide", "auto"), rtl)
    val context = LocalContext.current
    val resolution = if (v.height > 0) "${v.width}×${v.height}" else t("صوت", "Audio")
    val actions = listOfNotNull<Pair<String, () -> Unit>>(
        t("تشغيل", "Play") to play,
        t("مشاركة", "Share") to { dialog = "share" },
        t("تحديد", "Select") to pick.toggle,
        (if (favorite) t("إزالة من المفضلة", "Unfavorite") else t("إضافة للمفضلة", "Favorite")) to
            { io { Repo.toggleFavorite(v.uri, "fav", v.title, v.channel, v.thumbnail) }; Unit },
        t("إعادة تسمية", "Rename") to { dialog = "rename" },
        t("إضافة إلى قائمة", "Add to list") to addToList,
        if (userListId != 0L) t("إزالة من هذه القائمة", "Remove from this list") to { io { Repo.library.removeFromList(userListId, v.uri) }; Unit } else null,
        t("نقل إلى مجلد", "Move to folder") to { dialog = "move" },
        t("أدوات (قص، صوت…)", "Tools (cut, audio…)") to { dialog = "tools" },
        t("معلومات الملف", "File info") to { dialog = "info" },
        t("حذف", "Delete") to { dialog = "delete" }
    )
    val menu: @Composable () -> Unit = { if (!pick.selecting) Menu(actions) }

    val details: @Composable ColumnScope.() -> Unit = {
        Text((if (favorite) "♥ " else "") + v.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (v.channel.isNotEmpty()) Text(
            v.channel, Modifier.clickable { openChannelInLibrary(v.channel) }, maxLines = 1,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary
        )
        Text(
            "${fmtTime(v.durationMs / 1000)} • ${fmtBytes(v.sizeBytes)} • $resolution\n" +
                listOfNotNull(
                    if (v.views > 0) shortCount(v.views) + t(" مشاهدة", " views") else null,
                    if (v.publishedAt > 0) fmtDate(v.publishedAt) else fmtDate(v.addedAt)
                ).joinToString(" • "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
        )
    }
    val cover: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier.clip(RoundedCornerShape(10.dp)).then(
                // ضغطة مطوّلة على الغلاف = معاينة متحركة، وعلى باقي البطاقة = تحديد
                if (onPreview == null) Modifier else Modifier.combinedClickable(
                    onClick = { if (pick.selecting) pick.toggle() else if (TapGuard.ok()) play() },
                    onLongClick = { if (!pick.selecting) onPreview() else pick.toggle() }
                )
            )
        ) {
            Thumb(v.thumbnail, Modifier.matchParentSize())
            WatchBar(watched)
            SelectMark(pick)
        }
    }
    val ring = if (pick.selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)) else Modifier
    ElevatedCard(
        Modifier.fillMaxWidth().pressFx(12.dp).then(ring)
            .combinedClickable(onClick = { if (pick.selecting) pick.toggle() else if (TapGuard.ok()) play() }, onLongClick = pick.toggle)
    ) {
        when (mode) {
            // العرض الكبير يشبه يوتيوب: غلاف عريض ثم صورة القناة والعنوان
            "grid" -> Column {
                Box {
                    cover(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    Text(
                        fmtTime(v.durationMs / 1000),
                        Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall
                    )
                }
                Row(Modifier.padding(vertical = 6.dp)) {
                    ChannelAvatar(v.channel.ifBlank { v.title }, 36, Modifier.padding(8.dp))
                    Column(Modifier.weight(1f).padding(vertical = 6.dp), content = details)
                    menu()
                }
            }
            // مربعات صغيرة في عمودين
            "tiles" -> Column {
                Box {
                    cover(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    Text(
                        fmtTime(v.durationMs / 1000),
                        Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall
                    )
                }
                Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        if (v.channel.isNotEmpty()) Text(
                            v.channel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                        )
                    }
                    menu()
                }
            }
            // قائمة مضغوطة: سطر واحد لكل فيديو
            "compact" -> Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (coverFirst) cover(Modifier.size(72.dp, 42.dp))
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text((if (favorite) "♥ " else "") + v.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOf(v.channel, fmtTime(v.durationMs / 1000), fmtBytes(v.sizeBytes)).filter { it.isNotEmpty() }.joinToString(" • "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
                if (!coverFirst) cover(Modifier.size(72.dp, 42.dp))
                menu()
            }
            else -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (coverFirst) cover(Modifier.size(120.dp, 70.dp))
                Column(Modifier.weight(1f).padding(horizontal = 8.dp), content = details)
                if (!coverFirst) cover(Modifier.size(120.dp, 70.dp))
                menu()
            }
        }
    }

    val close = { dialog = "" }
    when (dialog) {
        "rename" -> Input(t("اسم جديد", "New name"), v.title, close) { name -> io { Storage.rename(v, name) } }
        "delete" -> Confirm(t("حذف الملف نهائيًا؟\n", "Delete file permanently?\n") + v.title, close) { io { Storage.remove(v) } }
        "tools" -> ToolsDialog(v, close, { dialog = "cut" }, { dialog = "audio" })
        "audio" -> AudioFormatDialog(v, close)
        "cut" -> CutDialog(v, 0, close)
        "info" -> AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(close) { Text(t("إغلاق", "Close")) } },
            title = { Text(v.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    listOf(
                        t("القناة", "Channel") to v.channel, t("القائمة", "Playlist") to v.playlist,
                        t("المدة", "Duration") to fmtTime(v.durationMs / 1000), t("الحجم", "Size") to fmtBytes(v.sizeBytes),
                        t("الدقة", "Resolution") to resolution, t("الصيغة", "Format") to v.format,
                        t("تاريخ الإضافة", "Date added") to fmtDate(v.addedAt),
                        t("تاريخ النشر", "Published") to (if (v.publishedAt > 0) fmtDate(v.publishedAt) else ""),
                        t("المشاهدات", "Views") to (if (v.views > 0) "${v.views}" else ""),
                        t("الإعجابات", "Likes") to (if (v.likes > 0) "${v.likes}" else ""),
                        t("التعليقات", "Comments") to (if (v.commentCount > 0) "${v.commentCount}" else ""),
                        t("مرات التشغيل", "Plays") to (if (v.plays > 0) "${v.plays}" else ""),
                        t("الرابط الأصلي", "Source URL") to v.originalUrl,
                        t("الوصف", "Description") to v.description, t("المسار", "Path") to v.uri
                    ).filter { it.second.isNotEmpty() }.forEach { (k, value) -> Text("$k: $value") }
                }
            }
        )
        "move" -> MoveDialog(listOf(v), playlists) { dialog = "" }
        "share" -> ShareDialog(listOf(v), v.title, close)
    }
}

/** يحدد البطاقات تحت إصبعين يتحركان معًا فوق القائمة، ويمنع التمرير أثناء ذلك. */
private fun Modifier.twoFingerSelect(enabled: Boolean, state: LazyGridState, onHit: (Long) -> Unit): Modifier =
    if (!enabled) this else this.pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val down = event.changes.filter { it.pressed }
                if (down.size >= 2) {
                    down.forEach { change ->
                        change.consume()
                        val hit = state.layoutInfo.visibleItemsInfo.firstOrNull {
                            pointInRect(change.position.x, change.position.y, it.offset.x, it.offset.y, it.size.width, it.size.height)
                        }
                        (hit?.key as? Long)?.let(onHit)
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }

/** معاينة متحركة صامتة للفيديو بدون فتحه؛ الضغط خارجها يغلقها. */
@Composable
private fun CoverPreview(v: VideoEntity, onPlay: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val player = remember(v.uri) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            volume = 0f
            setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.parse(v.uri)))
            prepare()
        }
    }
    val start = previewStartMs(v.durationMs)
    LaunchedEffect(player) {
        player.seekTo(start)
        player.play()
        while (true) {
            delay(6_000)
            player.seekTo(start)
            player.play()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    val none = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val ratio = if (v.width > 0 && v.height > 0) (v.width.toFloat() / v.height).coerceIn(0.5f, 2f) else 16f / 9f
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(interactionSource = none, indication = null, onClick = onClose),
        Alignment.Center
    ) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 420.dp).clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(interactionSource = none, indication = null) { }
        ) {
            Box(Modifier.fillMaxWidth().heightIn(max = 460.dp).aspectRatio(ratio).background(Color.Black)) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        androidx.media3.ui.PlayerView(ctx).apply {
                            useController = false
                            this.player = player
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.player = null }
                )
            }
            Text(v.title, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClose) { Text(t("إغلاق", "Close")) }
                Button(onPlay) { Text(t("تشغيل", "Play")) }
            }
        }
    }
}
