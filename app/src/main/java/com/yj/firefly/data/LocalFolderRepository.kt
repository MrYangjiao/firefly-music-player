package com.yj.firefly.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.yj.firefly.lyrics.MetaCleaner
import android.media.MediaMetadataRetriever
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * 用户手动添加的本地音乐目录。
 *
 * 与旧的 MediaStore 全机扫描不同：歌曲只来自用户在 SAF 里手动选择的文件夹；
 * 顶部横条在这些目录标签间切换，列表只显示对应目录下的音频。
 */
class LocalFolderRepository(private val context: Context) {

    companion object {
        private const val PREFS = "firefly_prefs"
        private const val KEY_FOLDERS = "music_folders"
        private const val KEY_FOLDERS_ORDER = "music_folders_order"
        private val AUDIO_MIME_PREFIX = "audio/"

        /** 元数据解析并发上限，避免大目录下 CPU/内存瞬间冲高。 */
        private const val MAX_CONCURRENCY = 6
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 歌曲元数据本地索引：冷启动快速上屏，后台按文件更新时间增量更新。 */
    private val indexRepo = SongIndexRepository(context)

    /** 已添加目录：treeUri -> 展示名（目录名）。按持久化的有序列表返回，兼容旧 Set 数据。 */
    fun savedFolders(): LinkedHashMap<Uri, String> {
        val out = LinkedHashMap<Uri, String>()
        // 旧集合里读出 uri -> 名，作为兜底与补全来源。
        val raw = prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()
        val byUri = HashMap<Uri, String>()
        raw.forEach { entry ->
            val parts = entry.split("||", limit = 2)
            runCatching {
                val uri = Uri.parse(parts[0])
                val stored = if (parts.size > 1) parts[1] else parts[0]
                byUri[uri] = shortName(stored)
            }
        }
        // 有序列表优先：按保存顺序回填。
        val order = prefs.getString(KEY_FOLDERS_ORDER, null)
            ?.takeIf { it.isNotEmpty() }?.split("\n") ?: emptyList()
        order.forEach { entry ->
            val parts = entry.split("||", limit = 2)
            runCatching {
                val uri = Uri.parse(parts[0])
                if (byUri.containsKey(uri)) {
                    val name = if (parts.size > 1) shortName(parts[1]) else byUri[uri]!!
                    out[uri] = name
                    byUri.remove(uri)
                }
            }
        }
        // 旧集合里缺失于有序列表的目录追加在后。
        byUri.forEach { (uri, name) -> out[uri] = name }
        return out
    }

    /** 只取路径最后一段：共享/Music/英文 -> 英文。 */
    private fun shortName(raw: String): String {
        val cleaned = raw.trim().substringAfterLast('/').ifEmpty { raw.trim() }
        return cleaned.ifEmpty { "音乐文件夹" }
    }

    /** 新增目录并持久化读、写权限（写权限用于回写标签）。 */
    fun addFolder(treeUri: Uri, displayName: String) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val folders = savedFolders()
        folders[treeUri] = displayName
        persist(folders)
    }

    /** 移除某目录（不删除文件，仅取消本应用内的入口与持久授权，并清掉本地索引）。 */
    suspend fun removeFolder(treeUri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val folders = savedFolders()
        folders.remove(treeUri)
        memoryCache.remove(treeUri)
        persist(folders)
        // 同步清掉该目录在本地索引表中的残留条目，避免下次冷启动先上屏已不存在的歌。
        indexRepo.deleteByFolder(treeUri.toString())
    }

    /** 对已保存目录补登读、写持久权限，避免旧授权缺写权限导致标签写回失败。 */
    fun ensurePermissions() {
        savedFolders().keys.forEach { treeUri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
    }

    /**
     * 读取目录的展示名：优先取系统显示名，只保留最后一段（去掉上级路径）；
     * 取不到时回退到 docId 末段。
     */
    fun displayNameOf(treeUri: Uri): String {
        var display: String? = null
        try {
            val rootDoc = DocumentsContract.getTreeDocumentId(treeUri)
            val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDoc)
            context.contentResolver.query(
                rootUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) display = cursor.getString(0)
            }
        } catch (_: Exception) {
        }
        val raw = display ?: runCatching {
            DocumentsContract.getTreeDocumentId(treeUri)
        }.getOrNull() ?: "音乐文件夹"
        return shortName(raw)
    }

    private fun persist(folders: LinkedHashMap<Uri, String>) {
        val entries = folders.map { (uri, name) -> "${uri}||$name" }
        prefs.edit()
            .putStringSet(KEY_FOLDERS, entries.toSet())
            .putString(KEY_FOLDERS_ORDER, entries.joinToString("\n"))
            .apply()
    }

    /** 按给定 Uri 顺序重排目录并持久化；未出现在列表里的目录按原相对顺序追加在后。 */
    fun reorder(orderedUris: List<Uri>) {
        val current = savedFolders()
        val result = LinkedHashMap<Uri, String>()
        orderedUris.forEach { uri -> current[uri]?.let { result[uri] = it } }
        current.forEach { (uri, name) -> if (!result.containsKey(uri)) result[uri] = name }
        persist(result)
    }

    /** 目录歌曲结果内存缓存：二次进入直接出列表，避免重复解析元数据。 */
    private val memoryCache = mutableMapOf<Uri, List<Song>>()

    /**
     * 使扫描缓存失效：传入具体 Uri 清对应目录；传 null 清空全部。
     * 用于歌曲增删/移动、标签改写后，避免重新打开仍读到旧缓存结果。
     */
    fun invalidateCache(uri: Uri? = null) {
        if (uri == null) memoryCache.clear() else memoryCache.remove(uri)
    }

    /** 正在扫描中的目录，防止重复触发同一目录的遍历。 */
    private val scanning = mutableSetOf<Uri>()

    /** 遍历指定目录下的音频文件，生成歌曲列表（后台线程）。命中本地索引且文件未变时复用索引。 */
    suspend fun songsInFolder(treeUri: Uri): List<Song> = withContext(Dispatchers.IO) {
        memoryCache[treeUri]?.let { return@withContext it }
        synchronized(scanning) {
            // 同一目录正在扫描时不重复遍历，先返回空，待本次扫描结束后重新进入即可出结果。
            if (!scanning.add(treeUri)) return@withContext emptyList()
        }
        try {
            val candidates = mutableListOf<Triple<Uri, String, Long>>()
            try {
                val rootDoc = DocumentsContract.getTreeDocumentId(treeUri)
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDoc)
                collectAudio(children, candidates, depth = 0)
            } catch (e: Exception) {
                Log.e("FireflyFolder", "遍历目录失败: $treeUri", e)
            }

            // 已有索引：文件修改时间未变的曲目直接复用，跳过重复的元数据读取。
            val existing = indexRepo.existingByFolder(treeUri.toString())

            // 限流并发读取元数据；协程取消时在每首解析前退出。
            val semaphore = Semaphore(MAX_CONCURRENCY)
            val songs = coroutineScope {
                candidates.map { (uri, name, mtime) ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            currentCoroutineContext().ensureActive()
                            val key = uri.toString()
                            val cached = existing[key]
                            if (cached != null && cached.fileUpdateMs == mtime) {
                                indexRepo.toSong(cached)
                            } else {
                                readSong(uri, name)
                            }
                        }
                    }
                }.awaitAll()
            }.filterNotNull()

            // 回写本地索引，供下次冷启动快速上屏。
            val mtimes = candidates.associate { it.first.toString() to it.third }
            val names = candidates.associate { it.first.toString() to it.second }
            indexRepo.persist(treeUri.toString(), songs, mtimes, names)

            memoryCache[treeUri] = songs
            songs
        } finally {
            synchronized(scanning) { scanning.remove(treeUri) }
        }
    }

    /** 递归收集音频文档候选（uri + 文件名 + 文件修改时间）。 */
    private fun collectAudio(
        parentUri: Uri,
        out: MutableList<Triple<Uri, String, Long>>,
        depth: Int
    ) {
        if (depth > 6) return
        context.contentResolver.query(
            parentUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val modCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idCol)
                val name = cursor.getString(nameCol) ?: continue
                val mime = cursor.getString(mimeCol) ?: ""
                val lastModified = if (cursor.isNull(modCol)) 0L else cursor.getLong(modCol)
                val childUri = DocumentsContract.buildDocumentUriUsingTree(parentUri, docId)
                if (mime.startsWith(AUDIO_MIME_PREFIX)) {
                    out += Triple(childUri, name, lastModified)
                } else if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    collectAudio(childUri, out, depth + 1)
                }
            }
        }
    }

    /** 从文档 Uri 重新读取元数据，返回最新的歌曲条目；读取失败返回 null。供标签改写后刷新用。 */
    suspend fun readMeta(uri: Uri, fallbackName: String): Song? = withContext(Dispatchers.IO) {
        readSong(uri, fallbackName)
    }

    /** 从音频文档读取元数据；读取失败返回 null。 */
    private fun readSong(uri: Uri, fallbackName: String): Song? {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            val title = MetaCleaner.cleanTitle(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            ).ifEmpty { fallbackName.removeSuffix(".mp3").removeSuffix(".flac").removeSuffix(".wav") }
            val artist = MetaCleaner.cleanArtist(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            )
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: ""
            val durationMs = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
            }.getOrDefault(0L)

            Song(
                id = uri.hashCode().toLong(),
                title = title.ifEmpty { "未知歌曲" },
                artist = artist.ifEmpty { "未知歌手" },
                album = album,
                albumId = null,
                durationMs = durationMs,
                contentUri = uri,
                albumArtUri = null
            )
        } catch (e: Exception) {
            Log.e("FireflyFolder", "读取音频元数据失败: $fallbackName", e)
            null
        } finally {
            try { retriever?.release() } catch (_: Exception) {}
        }
    }
}
