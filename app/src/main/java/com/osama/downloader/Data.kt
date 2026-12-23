package com.osama.downloader

import androidx.paging.PagingSource
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "videos", indices = [Index("uri", unique = true), Index("sha"), Index("addedAt")])
data class VideoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String = "", val title: String = "", val description: String = "", val channel: String = "",
    val originalUrl: String = "", val durationMs: Long = 0, val thumbnail: String = "",
    val sizeBytes: Long = 0, val width: Int = 0, val height: Int = 0, val format: String = "",
    val addedAt: Long = System.currentTimeMillis(), val playlist: String = "", val sha: String = "",
    // معلومات يوتيوب وقت التنزيل: تاريخ النشر (مللي ثانية، 0 = غير معروف) وعدد المشاهدات والإعجابات والتعليقات
    val publishedAt: Long = 0, val views: Long = 0, val likes: Long = 0, val commentCount: Long = 0,
    // عدد مرات تشغيله في هذا التطبيق (للترتيب بالأكثر تشغيلًا)
    val plays: Long = 0
)

@Entity(tableName = "channels", indices = [Index("url", unique = true)])
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String, val name: String, val image: String, val kind: String
)

@Entity(tableName = "playlists", indices = [Index("url", unique = true)])
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String, val name: String, val image: String, val kind: String
)

@Entity(tableName = "remote_items", indices = [Index(value = ["source", "url"], unique = true)])
data class RemoteItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String, val url: String, val title: String, val channel: String, val thumbnail: String,
    val seconds: Long, val published: String, val isNew: Boolean = false, val review: Boolean = false
)

/** قائمة تشغيل خاصة بالمستخدم: لا تنقل الملفات من المكتبة، فقط تجمع روابطها تحت اسم وغلاف. */
@Entity(tableName = "user_lists")
data class UserListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val cover: String = "", val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "user_list_items", primaryKeys = ["listId", "ref"])
data class UserListItemEntity(val listId: Long, val ref: String, val addedAt: Long = System.currentTimeMillis())

/** قائمة مع عدد فيديوهاتها وصورة أول فيديو (تُستخدم إن لم يُختر غلاف). */
data class UserListStat(val id: Long, val name: String, val cover: String, val createdAt: Long, val total: Int, val firstThumb: String?)

object St {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

@Entity(tableName = "downloads", indices = [Index("url", unique = true)])
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String, val mediaUrl: String, val title: String, val channel: String, val description: String,
    val thumbnail: String, val playlist: String, val hls: Boolean, val ext: String, val quality: String,
    val resumable: Boolean, val status: String = St.QUEUED, val done: Long = 0, val total: Long = 0,
    val speed: Long = 0, val error: String = "", val etag: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    // mediaUrl = مفتاح الجودة (0 أفضل، 720، m4a، mp3، extras) و folder = قالب المجلد
    val folder: String = "Download/{channel}", val extras: String = "", val stage: String = ""
)

@Entity(tableName = "queue")
data class QueueEntity(@PrimaryKey val downloadId: Long, val priority: Int, val position: Long)

data class DownloadRow(@Embedded val d: DownloadEntity, val priority: Int, val position: Long)

/** list = fav أو later. ref هو مسار الملف المحلي أو رابط الفيديو. */
@Entity(tableName = "favorites", primaryKeys = ["ref", "list"])
data class FavoriteEntity(
    val ref: String, val list: String, val title: String, val channel: String, val thumbnail: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "history")
data class WatchHistoryEntity(@PrimaryKey val uri: String, val positionMs: Long, val durationMs: Long, val watchedAt: Long)

@Entity(tableName = "settings")
data class SettingsEntity(@PrimaryKey val name: String, val value: String)

/** عدد ملفات القناة وحجمها لشاشة القنوات. */
data class ChannelStat(val channel: String, val total: Int, val bytes: Long)

/** قائمة تشغيل في المكتبة: اسمها وعدد ملفاتها وصورة أول ملف. */
data class PlaylistStat(val name: String, val total: Int, val bytes: Long, val thumb: String?)

@Dao
interface LibraryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(v: VideoEntity): Long
    @Update suspend fun update(v: VideoEntity)
    @Delete suspend fun delete(v: VideoEntity)
    @Query("SELECT COUNT(*) FROM videos") fun count(): Flow<Int>
    @Query("SELECT COALESCE(SUM(sizeBytes),0) FROM videos") fun totalSize(): Flow<Long>
    @Query("SELECT * FROM videos ORDER BY addedAt DESC LIMIT :n") fun recent(n: Int): Flow<List<VideoEntity>>
    @Query("SELECT * FROM videos ORDER BY sizeBytes DESC") suspend fun all(): List<VideoEntity>
    @Query("SELECT * FROM videos WHERE id = :id") suspend fun byId(id: Long): VideoEntity?
    @Query("SELECT * FROM videos WHERE sha = :sha LIMIT 1") suspend fun bySha(sha: String): VideoEntity?
    @Query("SELECT * FROM videos WHERE originalUrl = :url") suspend fun byUrl(url: String): List<VideoEntity>
    @RawQuery(observedEntities = [VideoEntity::class, FavoriteEntity::class, WatchHistoryEntity::class, UserListItemEntity::class])
    fun paged(query: SupportSQLiteQuery): PagingSource<Int, VideoEntity>
    @RawQuery suspend fun list(query: SupportSQLiteQuery): List<VideoEntity>
    @Query("SELECT DISTINCT channel FROM videos WHERE channel != '' ORDER BY channel") fun channelNames(): Flow<List<String>>
    @Query("SELECT channel, COUNT(*) AS total, COALESCE(SUM(sizeBytes), 0) AS bytes FROM videos WHERE channel != '' GROUP BY channel ORDER BY channel COLLATE NOCASE")
    fun channelStats(): Flow<List<ChannelStat>>
    @Query("SELECT * FROM videos WHERE channel = :channel ORDER BY addedAt DESC") suspend fun byChannel(channel: String): List<VideoEntity>
    @Query("SELECT * FROM videos WHERE width > 0 AND height >= width AND durationMs BETWEEN 1 AND 183000 ORDER BY addedAt DESC")
    fun shorts(): Flow<List<VideoEntity>>
    @Query("SELECT originalUrl FROM videos WHERE channel = :channel AND originalUrl LIKE 'http%' LIMIT 1")
    suspend fun urlOfChannel(channel: String): String?
    @Query("SELECT DISTINCT playlist FROM videos WHERE playlist != '' ORDER BY playlist") fun playlistNames(): Flow<List<String>>
    @Query(
        "SELECT playlist AS name, COUNT(*) AS total, COALESCE(SUM(sizeBytes), 0) AS bytes, " +
            "(SELECT v2.thumbnail FROM videos v2 WHERE v2.playlist = videos.playlist AND v2.thumbnail != '' LIMIT 1) AS thumb " +
            "FROM videos WHERE playlist != '' GROUP BY playlist ORDER BY playlist COLLATE NOCASE"
    )
    fun playlistStats(): Flow<List<PlaylistStat>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addFavorite(f: FavoriteEntity)
    @Query("DELETE FROM favorites WHERE ref = :ref AND list = :list") suspend fun removeFavorite(ref: String, list: String)
    @Query("SELECT * FROM favorites WHERE list = :list ORDER BY addedAt DESC") fun favorites(list: String): Flow<List<FavoriteEntity>>
    @Query("SELECT COUNT(*) FROM favorites WHERE ref = :ref AND list = :list") suspend fun isFavorite(ref: String, list: String): Int
    @Query("UPDATE OR REPLACE favorites SET ref = :newRef WHERE ref = :oldRef") suspend fun moveFavorites(oldRef: String, newRef: String)
    @Query("DELETE FROM favorites WHERE ref = :ref") suspend fun removeAllFavorites(ref: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveHistory(h: WatchHistoryEntity)
    @Query("UPDATE videos SET plays = plays + 1 WHERE uri = :uri") suspend fun addPlay(uri: String)
    @Query("UPDATE videos SET plays = :plays WHERE uri = :uri") suspend fun setPlays(uri: String, plays: Long)
    @Query("SELECT * FROM history WHERE uri = :uri") suspend fun history(uri: String): WatchHistoryEntity?
    @Query("SELECT * FROM history WHERE positionMs > 0") fun histories(): Flow<List<WatchHistoryEntity>>
    @Query("UPDATE OR REPLACE history SET uri = :newUri WHERE uri = :oldUri") suspend fun moveHistory(oldUri: String, newUri: String)
    @Query("DELETE FROM history WHERE uri = :uri") suspend fun removeHistory(uri: String)

    // ---------- قوائم المستخدم ----------
    @Insert suspend fun addList(l: UserListEntity): Long
    @Query("UPDATE user_lists SET name = :name WHERE id = :id") suspend fun renameList(id: Long, name: String)
    @Query("UPDATE user_lists SET cover = :cover WHERE id = :id") suspend fun setListCover(id: Long, cover: String)
    @Query("DELETE FROM user_lists WHERE id = :id") suspend fun deleteList(id: Long)
    @Query("DELETE FROM user_list_items WHERE listId = :id") suspend fun deleteListItems(id: Long)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addToList(i: UserListItemEntity)
    @Query("DELETE FROM user_list_items WHERE listId = :id AND ref = :ref") suspend fun removeFromList(id: Long, ref: String)
    @Query("DELETE FROM user_list_items WHERE ref = :ref") suspend fun removeFromAllLists(ref: String)
    @Query("UPDATE OR REPLACE user_list_items SET ref = :newRef WHERE ref = :oldRef") suspend fun moveListItems(oldRef: String, newRef: String)
    @Query("SELECT * FROM user_lists ORDER BY createdAt") suspend fun listsOnce(): List<UserListEntity>
    @Query("SELECT * FROM user_list_items") suspend fun listItemsOnce(): List<UserListItemEntity>
    @Query("SELECT ref FROM user_list_items WHERE listId = :id") suspend fun refsOfList(id: Long): List<String>
    @Query(
        "SELECT l.id AS id, l.name AS name, l.cover AS cover, l.createdAt AS createdAt, COUNT(v.id) AS total, " +
            "(SELECT v2.thumbnail FROM user_list_items i2 JOIN videos v2 ON v2.uri = i2.ref WHERE i2.listId = l.id AND v2.thumbnail != '' " +
            "ORDER BY i2.addedAt LIMIT 1) AS firstThumb " +
            "FROM user_lists l LEFT JOIN user_list_items i ON i.listId = l.id LEFT JOIN videos v ON v.uri = i.ref " +
            "GROUP BY l.id ORDER BY l.createdAt"
    )
    fun listStats(): Flow<List<UserListStat>>
    @Query("SELECT i.listId AS listId FROM user_list_items i WHERE i.ref = :ref") suspend fun listsOf(ref: String): List<Long>

    @Query("SELECT * FROM settings") suspend fun settings(): List<SettingsEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(s: SettingsEntity)
    @Query("DELETE FROM settings") suspend fun clearSettings()
}

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(d: DownloadEntity): Long
    @Update suspend fun update(d: DownloadEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun setQueue(q: QueueEntity)
    @Query("SELECT d.*, q.priority AS priority, q.position AS position FROM downloads d JOIN queue q ON q.downloadId = d.id ORDER BY q.priority DESC, q.position ASC")
    fun rows(): Flow<List<DownloadRow>>
    @Query("SELECT d.* FROM downloads d JOIN queue q ON q.downloadId = d.id WHERE d.status = 'QUEUED' ORDER BY q.priority DESC, q.position ASC")
    suspend fun queued(): List<DownloadEntity>
    @Query("SELECT * FROM downloads WHERE id = :id") suspend fun byId(id: Long): DownloadEntity?
    @Query("SELECT * FROM downloads WHERE url = :url") suspend fun byUrl(url: String): DownloadEntity?
    @Query("SELECT status FROM downloads WHERE id = :id") suspend fun status(id: Long): String?
    @Query("UPDATE downloads SET status = :status, error = :error, speed = 0 WHERE id = :id") suspend fun setStatus(id: Long, status: String, error: String = "")
    @Query("UPDATE downloads SET done = :done, total = :total, speed = :speed, stage = :stage WHERE id = :id")
    suspend fun progress(id: Long, done: Long, total: Long, speed: Long, stage: String)
    @Query("UPDATE downloads SET title = :title WHERE id = :id") suspend fun setTitle(id: Long, title: String)
    @Query("DELETE FROM queue WHERE downloadId IN (SELECT id FROM downloads WHERE status = 'COMPLETED')") suspend fun clearHistoryQueue()
    @Query("DELETE FROM downloads WHERE status = 'COMPLETED'") suspend fun clearHistory()
    @Query("UPDATE downloads SET status = 'QUEUED', speed = 0 WHERE status = 'RUNNING'") suspend fun requeueRunning()
    @Query("UPDATE downloads SET status = 'PAUSED', speed = 0 WHERE status IN ('RUNNING','QUEUED')") suspend fun pauseAll()
    @Query("DELETE FROM downloads WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM queue WHERE downloadId = :id") suspend fun deleteQueue(id: Long)
}

@Dao
interface SourceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(c: ChannelEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(p: PlaylistEntity): Long
    @Delete suspend fun delete(c: ChannelEntity)
    @Delete suspend fun delete(p: PlaylistEntity)
    @Query("SELECT * FROM channels ORDER BY name") fun channels(): Flow<List<ChannelEntity>>
    @Query("SELECT * FROM playlists ORDER BY name") fun playlists(): Flow<List<PlaylistEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addItems(items: List<RemoteItemEntity>): List<Long>
    @Query("SELECT * FROM remote_items WHERE source = :source ORDER BY isNew DESC, id ASC") fun items(source: String): Flow<List<RemoteItemEntity>>
    @Query("SELECT COUNT(*) FROM remote_items WHERE source = :source") suspend fun itemCount(source: String): Int
    @Query("SELECT * FROM remote_items WHERE review = 1 ORDER BY id DESC") fun review(): Flow<List<RemoteItemEntity>>
    @Query("UPDATE remote_items SET review = :review WHERE id = :id") suspend fun setReview(id: Long, review: Boolean)
    @Query("UPDATE remote_items SET isNew = 0 WHERE source = :source") suspend fun markSeen(source: String)
    @Query("DELETE FROM remote_items WHERE source = :source") suspend fun deleteItems(source: String)
}

@Database(
    entities = [VideoEntity::class, ChannelEntity::class, PlaylistEntity::class, RemoteItemEntity::class,
        DownloadEntity::class, QueueEntity::class, FavoriteEntity::class, WatchHistoryEntity::class, SettingsEntity::class,
        UserListEntity::class, UserListItemEntity::class],
    version = 3, exportSchema = false
)
abstract class AppDb : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun downloads(): DownloadDao
    abstract fun sources(): SourceDao

    companion object {
        /** أضف هنا Migration لكل تغيير لاحق في الجداول مع رفع رقم version. */
        val MIGRATIONS = arrayOf<Migration>(object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN folder TEXT NOT NULL DEFAULT 'Download/{channel}'")
                db.execSQL("ALTER TABLE downloads ADD COLUMN extras TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE downloads ADD COLUMN stage TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE downloads SET mediaUrl = '0'")
            }
        }, object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE videos ADD COLUMN publishedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE videos ADD COLUMN views INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE videos ADD COLUMN likes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE videos ADD COLUMN commentCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE videos ADD COLUMN plays INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS user_lists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, cover TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS user_list_items (listId INTEGER NOT NULL, ref TEXT NOT NULL, addedAt INTEGER NOT NULL, PRIMARY KEY(listId, ref))")
            }
        })
    }
}
