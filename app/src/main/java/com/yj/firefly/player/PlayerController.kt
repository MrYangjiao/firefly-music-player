package com.yj.firefly.player

import android.content.ComponentName
import android.content.Context
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yj.firefly.data.AppLog
import com.yj.firefly.data.HistoryStore
import com.yj.firefly.data.LastPlayedStore
import com.yj.firefly.data.PlaybackStateStore
import com.yj.firefly.data.Song
import java.util.concurrent.Executor
/**
 * 播放器控制器：连接后台 PlaybackService，对外暴露 Kotlin 方法与状态流，
 * 不把 ExoPlayer / MediaController 类型漏到 UI。
 *
 * 队列规则：点歌时以当前展示集合建立队列；上下首在队列内循环。
 */
class PlayerController(private val context: Context) {

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    /** 当前播放队列 */
    private val queue = mutableListOf<Song>()

    /** 播放历史：歌曲 -> 最近一次播放时间戳；同一首重复播放会刷新时间并置顶。启动时从本地读回。 */
    private val history: MutableList<Pair<Song, Long>> =
        HistoryStore.load(context).toMutableList()

    /** 当前曲目（供 UI 观察） */
    val currentSong: MutableLiveData<Song?> = MutableLiveData(null)

    /** 播放状态：true 播放中 / false 暂停或未播放 */
    val isPlaying: MutableLiveData<Boolean> = MutableLiveData(false)

    /** 进度（毫秒）与总时长（毫秒），由播放进度轮询推动 */
    val playbackPosition: MutableLiveData<Long> = MutableLiveData(0L)
    val duration: MutableLiveData<Long> = MutableLiveData(0L)

    /** 播放模式：0 列表循环，1 单曲循环，2 随机 */
    val repeatMode: MutableLiveData<Int> = MutableLiveData(MODE_LIST)

    companion object {
        const val MODE_LIST = 0
        const val MODE_SINGLE = 1
        const val MODE_SHUFFLE = 2
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying.postValue(playing)
            // 暂停或被打断时落盘当前进度，避免恢复时回到上次保存点之后。
            if (!playing) persistState()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // 按 mediaId 反查本队列，避免洗牌模式下 ExoPlayer 内部索引与本队列顺序错位。
            val song = resolveSong(mediaItem?.mediaId)
            currentSong.postValue(song)
            duration.postValue(controller?.duration ?: 0L)
            if (song != null) {
                recordHistory(song)
                LastPlayedStore.save(context, song)
            }
            // 切歌后保存新队列下标，进度从 0 起。
            persistState(positionMs = 0L)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            duration.postValue(controller?.duration ?: 0L)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            android.util.Log.e("FireflyPlayer", "播放错误: ${error.message ?: error.errorCodeName}", error)
            com.yj.firefly.data.AppLog.recordCrash(context, error, "播放错误")
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            syncRepeatMode()
        }

        override fun onShuffleModeEnabledChanged(shuffleEnabled: Boolean) {
            syncRepeatMode()
        }
    }

    /** 按 mediaId（歌曲 id）在当前队列中反查歌曲；找不到返回 null。 */
    private fun resolveSong(mediaId: String?): Song? {
        if (mediaId.isNullOrEmpty()) return null
        return queue.firstOrNull { it.id.toString() == mediaId }
    }

    /** 正在从持久化状态恢复期间，跳过状态落盘，避免把已存进度覆盖成初始 0。 */
    private var restoring = false

    /** 把当前队列、曲目下标、进度、模式落盘，供进程回收/重开后恢复。 */
    private fun persistState(positionMs: Long? = null) {
        if (restoring || queue.isEmpty()) return
        val c = controller
        val index = if (c != null) {
            queue.indexOfFirst { it.id.toString() == c.currentMediaItem?.mediaId }
                .coerceAtLeast(0)
        } else 0
        val pos = positionMs ?: c?.currentPosition?.coerceAtLeast(0L) ?: 0L
        PlaybackStateStore.save(context, queue, index, pos, repeatMode.value ?: MODE_LIST)
    }

    /** 根据播放器实际状态反推当前模式并同步到 LiveData。 */
    private fun syncRepeatMode() {
        val c = controller ?: return
        val mode = when {
            c.shuffleModeEnabled -> MODE_SHUFFLE
            c.repeatMode == Player.REPEAT_MODE_ONE -> MODE_SINGLE
            else -> MODE_LIST
        }
        repeatMode.postValue(mode)
    }

    /** 连接后台服务（在 Application 初始化时调用一次） */
    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(context, token).buildAsync()
        controllerFuture?.addListener({
            // 连接失败兜底：取不到控制器时记录日志并释放 future，避免异常抛到主线程崩溃；
            // 清空后下次调用 connect() 可重新连接。
            val c = runCatching { controllerFuture?.get() }.getOrNull()
            if (c == null) {
                android.util.Log.e("FireflyPlayer", "MediaController 连接失败")
                runCatching { AppLog.recordCrash(context, IllegalStateException("MediaController 连接失败"), "播放器连接") }
                controllerFuture?.let { MediaController.releaseFuture(it) }
                controllerFuture = null
                return@addListener
            }
            controller = c
            controller?.addListener(playerListener)
            restoreSavedState()
        }, Executor { runnable ->
            android.os.Handler(android.os.Looper.getMainLooper()).post(runnable)
        })
    }

    /**
     * 冷启动恢复：优先恢复上次队列、当前曲目与进度（只 prepare 不播放）；
     * 无队列记录时回退到旧的单曲记录兜底。服务里已有曲目则不覆盖。
     */
    private fun restoreSavedState() {
        val c = controller ?: return
        if (c.mediaItemCount > 0) return
        restoring = true
        try {
            val saved = PlaybackStateStore.load(context)
            if (saved != null && saved.queue.isNotEmpty()) {
                queue.clear()
                queue.addAll(saved.queue)
                c.setMediaItems(saved.queue.map { buildMediaItem(it) }, saved.index, saved.positionMs)
                c.prepare()
                applyMode(saved.repeatMode)
                currentSong.postValue(queue.getOrNull(saved.index))
                return
            }
            val legacy = LastPlayedStore.load(context) ?: return
            queue.clear()
            queue.add(legacy)
            c.setMediaItems(listOf(buildMediaItem(legacy)), 0, 0L)
            c.prepare()
            currentSong.postValue(legacy)
        } finally {
            restoring = false
        }
    }

    private fun buildMediaItem(song: Song): MediaItem =
        MediaItem.Builder()
            .setMediaId(song.id.toString())
            .setUri(song.contentUri)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .build()
            )
            .build()

    /** 断开连接，释放控制器 */
    fun release() {
        controller?.removeListener(playerListener)
        val future = controllerFuture
        if (future != null) MediaController.releaseFuture(future)
        controller = null
        controllerFuture = null
    }

    /** 用给定队列播放指定位置的歌曲 */
    fun playQueue(songs: List<Song>, startIndex: Int) {
        queue.clear()
        queue.addAll(songs)
        val items = songs.map { buildMediaItem(it) }
        val c = controller ?: return
        c.setMediaItems(items, startIndex, 0L)
        c.prepare()
        c.play()
        LastPlayedStore.save(context, songs[startIndex])
        persistState(positionMs = 0L)
    }

    fun playPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    /** 仅暂停，不切换状态（睡眠定时到点调用）。 */
    fun pause() {
        controller?.pause()
    }

    fun next() {
        controller?.seekToNext()
    }

    fun previous() {
        controller?.seekToPrevious()
    }

    /** 当前播放队列只读快照，供队列弹窗展示。 */
    fun queueSnapshot(): List<Song> = queue.toList()

    /** 记录一次播放：去掉旧记录后追加，保证时间最新，并落盘到本地。 */
    private fun recordHistory(song: Song) {
        history.removeAll { it.first.id == song.id }
        history.add(song to System.currentTimeMillis())
        HistoryStore.save(context, history)
    }

    /** 最近播放快照：按播放时间倒序（最新在前）。 */
    fun historySnapshot(): List<Song> =
        history.sortedByDescending { it.second }.map { it.first }

    /** 清空播放历史：同时清掉内存记录与本地持久化。 */
    fun clearHistory() {
        history.clear()
        HistoryStore.clear(context)
    }

    /** 跳到队列指定位置并播放。 */
    fun playAt(index: Int) {
        if (index in queue.indices) controller?.seekTo(index, 0L)
    }

    /** 播放指定歌曲：在当前队列中找到它并切过去。 */
    fun playSong(target: Song) {
        val index = queue.indexOfFirst { it.id == target.id }
        if (index >= 0) controller?.seekTo(index, 0L)
    }

    /** 标签改写后，替换队列与当前曲中的对应条目（不改动播放位置）。 */
    fun replaceQueueSong(updated: Song) {
        val idx = queue.indexOfFirst { it.id == updated.id }
        if (idx >= 0) queue[idx] = updated
        if (currentSong.value?.id == updated.id) currentSong.postValue(updated)
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        persistState()
    }

    /** 顺序切换：列表循环 → 单曲循环 → 随机 → 列表循环。 */
    fun cycleRepeatMode() {
        val c = controller ?: return
        val next = when (repeatMode.value ?: MODE_LIST) {
            MODE_LIST -> MODE_SINGLE
            MODE_SINGLE -> MODE_SHUFFLE
            else -> MODE_LIST
        }
        applyMode(next)
    }

    private fun applyMode(mode: Int) {
        val c = controller ?: return
        when (mode) {
            MODE_SINGLE -> {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_ONE
            }
            MODE_SHUFFLE -> {
                c.repeatMode = Player.REPEAT_MODE_OFF
                c.shuffleModeEnabled = true
            }
            else -> {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_ALL
            }
        }
        repeatMode.value = mode
    }

    /** 刷新当前进度（UI 定时调用） */
    fun updatePosition() {
        val c = controller ?: return
        playbackPosition.postValue(c.currentPosition.coerceAtLeast(0L))
        duration.postValue(c.duration.coerceAtLeast(0L))
    }
}
