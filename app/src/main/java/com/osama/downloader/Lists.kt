package com.osama.downloader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * قوائم المستخدم (مجموعات): اسم وغلاف وفيديوهات تُشير إلى ملفات المكتبة نفسها،
 * فلا يُنقل أي ملف من مكانه ويبقى كل فيديو ظاهرًا في المكتبة العامة.
 */
object UserLists {
    suspend fun create(name: String, cover: String = ""): Long =
        Repo.library.addList(UserListEntity(name = name.trim().take(80), cover = cover))

    suspend fun addAll(listId: Long, refs: List<String>) {
        refs.forEach { Repo.library.addToList(UserListItemEntity(listId, it)) }
    }

    suspend fun delete(id: Long) {
        val cover = Repo.library.listsOnce().firstOrNull { it.id == id }?.cover.orEmpty()
        Repo.library.deleteListItems(id)
        Repo.library.deleteList(id)
        if (cover.startsWith("/")) runCatching { File(cover).delete() }
    }

    /** يغيّر غلاف القائمة ويحذف الغلاف المخصص القديم. صورة فارغة = غلاف أول فيديو. */
    suspend fun setCover(id: Long, cover: String) {
        val old = Repo.library.listsOnce().firstOrNull { it.id == id }?.cover.orEmpty()
        Repo.library.setListCover(id, cover)
        if (old.startsWith("/") && old != cover) runCatching { File(old).delete() }
    }
}

/** بطاقة قائمة: غلافها المخصص أو غلاف أول فيديو فيها، واسمها وعدد فيديوهاتها. */
@Composable
fun UserListCard(stat: UserListStat, modifier: Modifier, onClick: () -> Unit) {
    ElevatedCard(modifier.pressFx(12.dp).clickable { if (TapGuard.ok()) onClick() }) {
        Column(Modifier.fillMaxWidth()) {
            Box {
                Thumb(stat.cover.ifEmpty { stat.firstThumb.orEmpty() }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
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

/** بطاقة «قائمة جديدة» في آخر شبكة القوائم. */
@Composable
fun NewListCard(modifier: Modifier, onClick: () -> Unit) {
    ElevatedCard(modifier.pressFx(12.dp).clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().aspectRatio(16f / 9f + 0.35f), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(Icons.Default.Add, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
            Text(t("قائمة جديدة", "New list"), color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * إنشاء قائمة أو تعديل اسمها وغلافها. بلا غلاف مخصص يظهر غلاف أول فيديو فيها.
 * بعد الإنشاء يُستدعى then بمعرّف القائمة الجديدة (لإضافة فيديوهات محددة إليها مثلًا).
 */
@Composable
fun ListEditDialog(existing: UserListStat?, close: () -> Unit, then: suspend (Long) -> Unit = {}) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var cover by remember { mutableStateOf(existing?.cover.orEmpty()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        io {
            val saved = Storage.importCover(uri)
            if (saved == null) toast(t("تعذر قراءة الصورة", "Could not read the image"))
            else cover = saved
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (existing == null) t("قائمة جديدة", "New list") else t("تعديل القائمة", "Edit list")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(t("اسم القائمة", "List name")) })
                Thumb(cover.ifEmpty { existing?.firstThumb.orEmpty() }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ picker.launch(arrayOf("image/*")) }) { Text(t("اختيار صورة", "Pick image")) }
                    if (cover.isNotEmpty()) OutlinedButton({ cover = "" }) { Text(t("غلاف أول فيديو", "First video cover")) }
                }
                Text(
                    t("بدون صورة مخصصة يُستخدم غلاف أول فيديو في القائمة.", "Without a custom image, the first video's cover is used."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                )
            }
        },
        confirmButton = {
            TextButton({
                if (name.isBlank()) {
                    toast(t("اكتب اسم القائمة", "Enter a list name"))
                    return@TextButton
                }
                close()
                io {
                    if (existing == null) then(UserLists.create(name, cover))
                    else {
                        Repo.library.renameList(existing.id, name.trim().take(80))
                        if (cover != existing.cover) UserLists.setCover(existing.id, cover)
                    }
                }
            }) { Text(t("حفظ", "Save")) }
        },
        dismissButton = { TextButton(close) { Text(t("إلغاء", "Cancel")) } }
    )
}

/** إضافة فيديو أو أكثر إلى قائمة (أو إزالة فيديو واحد منها)، مع إنشاء قائمة جديدة من نفس النافذة. */
@Composable
fun AddToListDialog(videos: List<VideoEntity>, lists: List<UserListStat>, close: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val single = videos.singleOrNull()
    val member by produceState(emptySet<Long>(), refresh, single?.uri) {
        value = if (single == null) emptySet() else withContext(Dispatchers.IO) { Repo.library.listsOf(single.uri).toSet() }
    }
    if (creating) {
        ListEditDialog(null, { creating = false }) { id ->
            UserLists.addAll(id, videos.map { it.uri })
            toast(t("أُضيف إلى القائمة الجديدة", "Added to the new list"))
        }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(t("إضافة إلى قائمة", "Add to list") + if (videos.size > 1) " (${videos.size})" else "") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (lists.isEmpty()) Text(t("لا توجد قوائم بعد. أنشئ أول قائمة.", "No lists yet. Create your first one."), color = MaterialTheme.colorScheme.outline)
                lists.forEach { list ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            io {
                                if (single != null && list.id in member) {
                                    Repo.library.removeFromList(list.id, single.uri)
                                } else {
                                    UserLists.addAll(list.id, videos.map { it.uri })
                                    if (single == null) toast(t("أُضيفت ${videos.size} فيديوهات إلى ", "Added ${videos.size} videos to ") + list.name)
                                }
                                refresh++
                            }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (single != null) Checkbox(list.id in member, null, Modifier.padding(end = 8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${list.total} " + t("فيديو", "videos"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                TextButton({ creating = true }) { Text(t("+ قائمة جديدة", "+ New list")) }
            }
        },
        confirmButton = { TextButton(close) { Text(t("تم", "Done")) } }
    )
}
