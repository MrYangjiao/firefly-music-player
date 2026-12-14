package com.yj.firefly.lyrics

import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 授权目录中一条 `.lrc` 索引项。
 */
data class LrcEntry(
    /** 规范化后的文件名（去扩展名、去括号注释、小写），用于匹配 */
    val normalizedName: String,
    /** 展示用原始文件名 */
    val displayName: String,
    /** 文档 Uri，可直接打开读取 */
    val uri: Uri,
    /** 歌曲时长（毫秒，索引阶段不可知，匹配时以歌曲为准） */
    val size: Long
)

/**
 * SAF 歌词目录管理：持久化授权、遍历建立索引、按歌曲信息匹配。
 *
 * 设计要点（方案 §3.5）：
 * - 授权目录后遍历一次建索引，之后匹配只查索引，不每次遍历。
 * - 匹配综合标题、歌手、专辑、时长；多候选得分接近时由上层提示选择，不静默任选。
 * - 授权被撤销或文件失效时返回 null，界面提示"歌词文件不可访问"，不影响播放。
 */
class LyricsDirectoryManager(private val context: Context) {

    companion object {
        private const val PREFS = "firefly_prefs"
        private const val KEY_TREE_URI = "lrc_tree_uri"
        private const val MIME_LRC = "audio/lrc"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 已持久化的目录 Uri（可能已被撤销授权），未授权返回 null。 */
    fun savedTreeUri(): Uri? = prefs.getString(KEY_TREE_URI, null)?.let { Uri.parse(it) }

    /** 是否存在仍有效的目录授权。 */
    fun hasValidPermission(): Boolean {
        val tree = savedTreeUri() ?: return false
        return context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
    }

    /** 清除已保存的歌词目录配置记录（仅移除 App 内入口与授权记录，不删除本地文件）。 */
    fun clearPermission() {
        savedTreeUri()?.let { tree ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    tree, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        prefs.edit().remove(KEY_TREE_URI).apply()
    }

    /** 生成授权目录的系统选择 Intent（在 Activity 用 startForResult 调用）。 */
    fun openPickerIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)

    /** 授权回调：持久化该目录的读、写权限并保存 Uri（写权限用于保存本地歌词）。 */
    fun persistPermission(treeUri: Uri): Boolean {
        return try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            prefs.edit().putString(KEY_TREE_URI, treeUri.toString()).apply()
            true
        } catch (e: Exception) {
            android.util.Log.e("FireflyLyrics", "持久化目录授权失败", e)
            false
        }
    }

    /**
     * 遍历授权目录，建立 `.lrc` 索引。在后台线程执行。
     * @return 索引列表；目录未授权或遍历失败返回空列表。
     */
    suspend fun buildIndex(): List<LrcEntry> = withContext(Dispatchers.IO) {
        val tree = savedTreeUri() ?: return@withContext emptyList()
        val result = mutableListOf<LrcEntry>()
        try {
            val rootDoc = DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootDoc)
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    if (!name.lowercase(Locale.getDefault()).endsWith(".lrc")) continue
                    val docId = cursor.getString(idCol)
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    result += LrcEntry(
                        normalizedName = normalize(name.removeSuffix(".lrc")),
                        displayName = name,
                        uri = uri,
                        size = cursor.getLong(sizeCol)
                    )
                }
            }
        } catch (e: Exception) {
            // 授权失效或目录不可访问：返回空索引，上层提示重新授权。
            return@withContext emptyList()
        }
        result
    }

    /**
     * 在授权歌词目录写入（或覆盖）一份 `.lrc` 文件。
     * @param fileName 不含扩展名的文件名（通常用歌曲标题-歌手）
     * @param lrcText LRC 文本
     * @return 是否写入成功
     */
    suspend fun saveLrc(fileName: String, lrcText: String): Boolean = withContext(Dispatchers.IO) {
        val tree = savedTreeUri() ?: return@withContext false
        try {
            val rootDoc = DocumentsContract.getTreeDocumentId(tree)
            val parentUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootDoc)
            val safeName = sanitizeFileName(fileName)
            val displayName = "$safeName.lrc"

            // 同名已存在则覆盖，否则新建。
            val existing = findDocument(parentUri, displayName)
            val uri = if (existing != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, existing)
            } else {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    "audio/lrc",
                    displayName
                ) ?: return@withContext false
            }

            context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                stream.write(lrcText.toByteArray(Charsets.UTF_8))
            } ?: return@withContext false
            true
        } catch (e: Exception) {
            android.util.Log.e("FireflyLyrics", "写入本地歌词失败", e)
            false
        }
    }

    private fun findDocument(parentUri: Uri, displayName: String): String? {
        context.contentResolver.query(
            parentUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (cursor.getString(nameCol) == displayName) return cursor.getString(idCol)
            }
        }
        return null
    }

    /** 去掉文件名里的非法字符。 */
    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_").trim().ifEmpty { "lyrics" }
    }

    /**
     * 在索引中为一首歌曲打分匹配。
     *
     * 门槛规则（避免把目录里唯一一份 LRC 无条件配给所有歌）：
     * - 标题规范化后相等才视为强命中；标题明显包含对方且长度接近才视为弱命中；
     * - 弱命中还需歌手或专辑辅助印证；纯字符沾边、无任何辅助信息时判未命中；
     * - 无达标候选返回 null，交给上层走缓存/联网。
     */
    fun match(entries: List<LrcEntry>, title: String, artist: String, album: String, durationMs: Long): LrcEntry? {
        val normTitle = normalize(title)
        if (normTitle.isEmpty()) return null
        val normArtist = normalize(artist)
        val normAlbum = normalize(album)
        var best: LrcEntry? = null
        var bestScore = 0

        entries.forEach { entry ->
            val name = entry.normalizedName
            if (name.isEmpty()) return@forEach

            // 保存命名为"标题-歌手"：按首个 - 拆成标题段与歌手段，分别比对，避免整段文件名拉低标题匹配度。
            val parts = name.split("-", limit = 2)
            val nameTitle = parts[0]
            val nameArtist = if (parts.size > 1) parts[1] else ""

            val titleExact = nameTitle == normTitle
            val titleContains = nameTitle.contains(normTitle) || normTitle.contains(nameTitle)
            val closeContain = titleContains && closeLength(nameTitle, normTitle)
            val artistHit = normArtist.isNotEmpty() && nameArtist.isNotEmpty() &&
                (nameArtist.contains(normArtist) || normArtist.contains(nameArtist))
            val albumHit = normAlbum.isNotEmpty() && name.contains(normAlbum)

            var score = 0
            when {
                titleExact -> score += 50
                closeContain -> score += 30
                else -> return@forEach
            }
            if (artistHit) score += 15
            if (albumHit) score += 10

            // 弱标题匹配必须再有歌手/专辑印证；纯标题弱匹配不单独成立。
            if (!titleExact && !artistHit && !albumHit) return@forEach

            if (score > bestScore) {
                bestScore = score
                best = entry
            }
        }
        return best
    }

    /** 紧密包含：较短一方占较长一方长度的 70% 以上。 */
    private fun closeLength(a: String, b: String): Boolean {
        val shortLen = minOf(a.length, b.length)
        val longLen = maxOf(a.length, b.length)
        return longLen > 0 && shortLen.toDouble() / longLen >= 0.7
    }

    /** 规范化：去空格、统一小写、去掉括号及注释内容，便于宽松匹配。 */
    private fun normalize(raw: String): String {
        return raw
            .replace(Regex("\\([^)]*\\)|\\[[^]]*\\]"), "")
            .lowercase(Locale.getDefault())
            .replace(Regex("\\s+"), "")
            .trim()
    }

    /** 列出当前仍有效的持久化权限（用于排查）。 */
    fun activePermissions(): List<UriPermission> = context.contentResolver.persistedUriPermissions
}
