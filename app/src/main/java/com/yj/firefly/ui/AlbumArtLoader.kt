package com.yj.firefly.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import com.yj.firefly.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 封面加载：后台线程取图，主线程设置。
 *
 * 取图顺序：
 * 1. 系统 albumart 缩略图 Uri（albumId 对应）；
 * 2. 直接从音频文件内嵌元数据读取封面（MediaMetadataRetriever）；
 * 3. 都取不到时保留 ImageView 原有占位背景。
 *
 * 带内存缓存与按控件尺寸降采样，避免列表滑动时重复解码大图造成卡顿。
 */
object AlbumArtLoader {

    /** 封面位图缓存：key 为音频 Uri。 */
    private val cache = LruCache<String, Bitmap>(256)

    /** 已确认无封面的 Uri 标记：再次直接用占位图，不再重复打开文件/读内嵌封面。 */
    private val missing = android.util.ArraySet<String>()

    /** 封面控件目标边长（px），按 48dp、2 倍图估算。 */
    private fun targetSize(context: Context): Int {
        val density = context.resources.displayMetrics.density
        return (48 * density * 2).toInt()
    }

    fun load(
        context: Context,
        imageView: ImageView,
        albumArtUri: Uri?,
        audioUri: Uri?,
        placeholderRes: Int,
        scope: CoroutineScope
    ) {
        val key = audioUri?.toString() ?: albumArtUri?.toString()
        // 缓存命中：直接用，不再走后台读取。
        val cached = key?.let { cache.get(it) }
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        // 已确认无封面：直接占位，避免滑动时反复解码。
        if (key != null && missing.contains(key)) {
            imageView.setImageResource(placeholderRes)
            return
        }
        imageView.setImageResource(placeholderRes)
        // 标记本次请求的 Uri，回调时比对，避免复用错位。
        imageView.setTag(R.id.albumArt, key)
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                readAlbumArt(context, albumArtUri, audioUri, targetSize(context))
            }
            // 控件已绑定到别的歌曲，丢弃本次结果。
            if (imageView.getTag(R.id.albumArt) != key) return@launch
            if (bitmap != null) {
                if (key != null) cache.put(key, bitmap)
                imageView.setImageBitmap(bitmap)
            } else {
                if (key != null) missing.add(key)
                imageView.setImageResource(placeholderRes)
            }
        }
    }

    private fun readAlbumArt(
        context: Context,
        albumArtUri: Uri?,
        audioUri: Uri?,
        reqPx: Int
    ): Bitmap? {
        // 1. 系统 albumart
        if (albumArtUri != null) {
            try {
                context.contentResolver.openInputStream(albumArtUri)?.use { stream ->
                    decodeSampledByteArray(stream.readBytes(), reqPx)?.let { return it }
                }
            } catch (_: Exception) {
                // 缩略图不可用，继续走内嵌封面。
            }
        }
        // 2. 音频内嵌封面
        if (audioUri != null) {
            var retriever: android.media.MediaMetadataRetriever? = null
            try {
                retriever = android.media.MediaMetadataRetriever()
                retriever.setDataSource(context, audioUri)
                val bytes = retriever.embeddedPicture ?: return null
                decodeSampledByteArray(bytes, reqPx)?.let { return it }
            } catch (_: Exception) {
                return null
            } finally {
                try { retriever?.release() } catch (_: Exception) {}
            }
        }
        return null
    }

    private fun decodeSampledByteArray(bytes: ByteArray, reqPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, reqPx)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun sampleSize(outW: Int, outH: Int, reqPx: Int): Int {
        if (outW <= 0 || outH <= 0) return 1
        var sample = 1
        while (outW / sample >= reqPx * 2 || outH / sample >= reqPx * 2) sample *= 2
        return sample
    }
}
