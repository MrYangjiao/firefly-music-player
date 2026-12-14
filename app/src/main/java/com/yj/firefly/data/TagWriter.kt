package com.yj.firefly.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/**
 * 音频文件标签写入器：直接改写音频文件本身的标题/艺术家标签并覆写回原文件。
 *
 * 安全流程（避免覆写失败损坏原文件）：
 * 1. 先把原文件完整复制到缓存作为备份，并做可用空间预检；
 * 2. 在新临时副本上改标签并提交；
 * 3. 重读新副本，校验文件可解析、非空、标签已更新；
 * 4. 校验通过后再覆写原 SAF 文档；覆写或写后校验异常时，从备份回滚；回滚仍失败则把备份留存到应用私有目录；
 * 5. 覆写后再次打开原文件，确认仍可正常访问。
 *
 * 写入失败抛异常，由调用方提示；本类不做应用内标签覆盖兜底。
 */
object TagWriter {

    /**
     * 改写指定音频文件的标题、艺术家。
     * @return true 表示写入成功；失败抛异常。
     */
    suspend fun writeTags(
        context: Context,
        sourceUri: Uri,
        newTitle: String,
        newArtist: String
    ): Boolean = withContext(Dispatchers.IO) {
        val ext = extensionOf(sourceUri)
        val stamp = System.currentTimeMillis()
        val backupFile = File(context.cacheDir, "tag_backup_$stamp.$ext")
        val newFile = File(context.cacheDir, "tag_new_$stamp.$ext")
        // 是否已尝试覆写原文件：用于判断失败时是否需要回滚。
        var writeAttempted = false

        try {
            // 1. 完整备份原文件到缓存。
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                backupFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("无法读取原音频文件")
            val backupSize = backupFile.length()
            if (backupSize <= 0) throw IllegalStateException("原音频文件为空，已中止")

            // 2. 空间预检：备份 + 新副本至少需要约两倍原文件空间。
            ensureFreeSpace(context, backupSize)

            // 3. 在新副本上修改标签并提交。
            backupFile.inputStream().use { it.copyTo(newFile.outputStream()) }
            val audioFile = AudioFileIO.read(newFile)
            val tag = audioFile.tagOrCreateAndSetDefault
            if (newTitle.isNotBlank()) tag.setField(FieldKey.TITLE, newTitle.trim())
            if (newArtist.isNotBlank()) tag.setField(FieldKey.ARTIST, newArtist.trim())
            audioFile.commit()

            // 4. 校验新副本：可重读、非空、标签已生效。
            verifyNewFile(newFile, newTitle.trim(), newArtist.trim())

            // 5. 覆写回原文档。
            writeAttempted = true
            writeBack(context, sourceUri, newFile)

            // 6. 覆写后确认原文件仍可正常访问；校验异常则回滚备份。
            try {
                verifyWritten(context, sourceUri)
            } catch (e: Exception) {
                Log.e("FireflyTag", "写后校验失败，尝试回滚", e)
                restoreBackup(context, sourceUri, backupFile)
                throw IllegalStateException("写入后校验未通过，原文件已恢复", e)
            }

            true
        } catch (e: Exception) {
            // 已覆写但中途失败：尝试用备份回滚；回滚失败则留存备份副本。
            if (writeAttempted) {
                runCatching { restoreBackup(context, sourceUri, backupFile) }
                    .onFailure { rollbackError ->
                        Log.e("FireflyTag", "回滚失败，留存备份副本", rollbackError)
                        retainBackup(context, backupFile)
                    }
            }
            Log.e("FireflyTag", "write tags failed", e)
            throw e
        } finally {
            backupFile.delete()
            newFile.delete()
        }
    }

    /** 空间预检：缓存可用空间需不小于原文件的两倍再加 8MB 余量。 */
    private fun ensureFreeSpace(context: Context, originalSize: Long) {
        val stat = StatFs(context.cacheDir.absolutePath)
        val available = stat.blockSizeLong * stat.availableBlocksLong
        val need = originalSize * 2 + 8L * 1024 * 1024
        if (available < need) {
            throw IllegalStateException("存储空间不足，无法安全改写标签")
        }
    }

    /** 校验新副本可解析、非空，且传入的非空标签已写入。 */
    private fun verifyNewFile(file: File, expectTitle: String, expectArtist: String) {
        if (file.length() <= 0) throw IllegalStateException("生成的新文件为空")
        val audioFile = AudioFileIO.read(file)
        val tag = audioFile.tagOrCreateAndSetDefault
        if (expectTitle.isNotEmpty()) {
            val actual = tag.getFirst(FieldKey.TITLE) ?: ""
            if (actual.trim() != expectTitle) throw IllegalStateException("标题标签校验未通过")
        }
        if (expectArtist.isNotEmpty()) {
            val actual = tag.getFirst(FieldKey.ARTIST) ?: ""
            if (actual.trim() != expectArtist) throw IllegalStateException("艺术家标签校验未通过")
        }
    }

    /** 把新副本完整写入原 SAF 文档（截断重写）。 */
    private fun writeBack(context: Context, uri: Uri, newFile: File) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            newFile.inputStream().use { it.copyTo(out) }
        } ?: throw IllegalStateException("无法写入原音频文件（输出流为空）")
    }

    /** 用备份副本回滚原文档。 */
    private fun restoreBackup(context: Context, uri: Uri, backup: File) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            backup.inputStream().use { it.copyTo(out) }
        } ?: throw IllegalStateException("回滚输出流为空")
    }

    /** 覆写后确认原文件仍可被正常打开读取。 */
    private fun verifyWritten(context: Context, uri: Uri) {
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            val probe = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            if (probe == null) Log.w("FireflyTag", "写后读取未取到元数据，仍视为可访问")
        } finally {
            try { retriever?.release() } catch (_: Exception) {}
        }
    }

    /** 回滚失败时把备份留存到私有 files 目录，避免被系统清理。 */
    private fun retainBackup(context: Context, backup: File) {
        runCatching {
            val dest = File(context.filesDir, backup.name)
            backup.copyTo(dest, overwrite = true)
            Log.e("FireflyTag", "原始文件备份已留存: ${dest.absolutePath}")
        }
    }

    /** 从文档 Uri 提取音频扩展名，取不到默认 mp3。 */
    private fun extensionOf(uri: Uri): String {
        val last = uri.lastPathSegment ?: return "mp3"
        val decoded = runCatching { Uri.decode(last) }.getOrDefault(last)
        val dot = decoded.lastIndexOf('.')
        return if (dot >= 0) decoded.substring(dot + 1).lowercase() else "mp3"
    }
}
