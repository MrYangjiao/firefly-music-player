package com.yj.firefly.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.yj.firefly.FireflyApp
import com.yj.firefly.R
import com.yj.firefly.data.Song
import com.yj.firefly.databinding.ActivityPlayerBinding
import com.yj.firefly.databinding.PlayerPageMainBinding
import com.yj.firefly.databinding.PlayerPageFullLyricBinding
import com.yj.firefly.lyrics.LyricsLoader
import com.yj.firefly.lyrics.LyricsState
import com.yj.firefly.lyrics.LrcLine
import com.yj.firefly.lyrics.LrcParser
import com.yj.firefly.lyrics.LyricsCandidate
import com.yj.firefly.player.PlayerController
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 播放页：左右两页。左页封面 + 信息 + 内嵌歌词，右页全屏歌词；底部进度与控制固定。
 */
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var mainPage: PlayerPageMainBinding
    private lateinit var fullPage: PlayerPageFullLyricBinding
    private lateinit var controller: PlayerController
    private lateinit var lyricsLoader: LyricsLoader
    private lateinit var mainLyricAdapter: LyricAdapter
    private lateinit var fullLyricAdapter: LyricAdapter

    private val progressHandler = Handler(Looper.getMainLooper())
    private var userSeeking = false

    private var currentSong: Song? = null

    /** 当前歌词加载协程；切歌时取消旧任务，避免旧结果串到新歌上。 */
    private var lyricsJob: Job? = null

    /** 当前歌词的原始 LRC 文本（联网/缓存/本地），用于保存到本地文件夹。 */
    private var currentRawText: String? = null

    /** 选完目录后是否自动执行一次保存。 */
    private var pendingSaveAfterPick = false

    /** 当前歌词是否处于可重试状态（联网失败 / 授权失效），用于状态区点击重试。 */
    private var retryable = false

    /** 歌词时间偏移（毫秒）：高亮计算用 播放进度 - 偏移量。 */
    private var offsetMs: Long = 0L

    /** SAF 授权目录选择结果：持久化权限后重新加载歌词。 */
    private val openTreePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri ?: return@registerForActivityResult
        val ok = lyricsLoader.directory().persistPermission(treeUri)
        pendingPickDir = false
        if (!ok) {
            showStatus("授权失败，请重试", retryable = true)
            return@registerForActivityResult
        }
        if (pendingSaveAfterPick) {
            pendingSaveAfterPick = false
            val song = currentSong
            val text = currentRawText
            if (song != null && !text.isNullOrEmpty()) doSaveLrc(song, text)
        } else {
            loadLyricsFor(currentSong)
        }
    }

    private val progressTick = object : Runnable {
        override fun run() {
            controller.updatePosition()
            progressHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.yj.firefly.data.Preferences.applyAccentTheme(this)
        com.yj.firefly.data.Preferences.applySystemBars(this)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        mainPage = PlayerPageMainBinding.inflate(layoutInflater)
        fullPage = PlayerPageFullLyricBinding.inflate(layoutInflater)

        controller = (application as FireflyApp).playerController
        lyricsLoader = LyricsLoader(this)
        lyricsLoader.offlineOnly = !com.yj.firefly.data.Preferences.isOnlineLyrics(this)
        offsetMs = 0L

        setupPager()
        setupLyricList()
        bindControls()
        observeState()
    }

    /** ViewPager2：第 0 页封面信息内嵌歌词，第 1 页全屏歌词。 */
    private fun setupPager() {
        binding.playerPager.offscreenPageLimit = 1
        binding.playerPager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = 2
            override fun getItemViewType(position: Int): Int = position
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val view = if (viewType == 0) mainPage.root else fullPage.root
                (view.parent as? android.view.ViewGroup)?.removeView(view)
                // ViewPager2 要求每页控件宽高填满整页，否则校验抛 IllegalStateException。
                view.layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.MATCH_PARENT
                )
                return object : RecyclerView.ViewHolder(view) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
        }
        // 第 1 页全屏歌词：隐藏底部播放条；回到第 0 页恢复。
        binding.playerPager.registerOnPageChangeCallback(
            object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    binding.bottomBar.visibility =
                        if (position == 1) android.view.View.GONE else android.view.View.VISIBLE
                }
            }
        )
    }

    private fun setupLyricList() {
        val mainLayout = LinearLayoutManager(this)
        mainPage.lyricList.layoutManager = mainLayout
        mainLyricAdapter = LyricAdapter(
            onActiveLineChange = { index ->
                if (index >= 0) mainLayout.scrollToPositionWithOffset(index, mainPage.lyricList.height / 2)
            },
            onLineClick = { line -> controller.seekTo(line.timeMs) }
        )
        mainPage.lyricList.adapter = mainLyricAdapter

        val fullLayout = LinearLayoutManager(this)
        fullPage.fullLyricList.layoutManager = fullLayout
        fullLyricAdapter = LyricAdapter(
            onActiveLineChange = { index ->
                if (index >= 0) fullLayout.scrollToPositionWithOffset(index, fullPage.fullLyricList.height / 2)
            },
            onLineClick = { line -> controller.seekTo(line.timeMs) }
        )
        fullPage.fullLyricList.adapter = fullLyricAdapter
    }

    /** 两页歌词同步提交。 */
    private fun submitLyrics(lines: List<LrcLine>, hasTiming: Boolean) {
        mainLyricAdapter.submit(lines, hasTiming)
        fullLyricAdapter.submit(lines, hasTiming)
    }

    /** 两页歌词同步更新高亮。 */
    private fun updateAllProgress(pos: Long) {
        mainLyricAdapter.updateProgress(pos)
        fullLyricAdapter.updateProgress(pos)
    }

    private fun bindControls() {
        binding.btnPlayPause.setOnClickListener { controller.playPause() }
        binding.btnNext.setOnClickListener { controller.next() }
        binding.btnPrevious.setOnClickListener { controller.previous() }
        binding.btnRepeatMode.setOnClickListener { controller.cycleRepeatMode() }

        binding.playerProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val total = controller.duration.value ?: 0L
                if (fromUser && total > 0) {
                    val target = (progress / 1000.0 * total).toLong()
                    controller.seekTo(target)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) { userSeeking = false }
        })

        // 状态区点击：需要选目录则拉起 SAF；联网失败/可重试则重新加载当前歌曲。
        mainPage.lyricStatus.setOnClickListener {
            if (pendingPickDir || !lyricsLoader.directory().hasValidPermission()) {
                pendingPickDir = false
                openTreePicker.launch(null)
            } else if (retryable) {
                loadLyricsFor(currentSong)
            }
        }

        mainPage.btnManualSearch.setOnClickListener { showManualSearchDialog() }
        mainPage.btnSearchLyrics.setOnClickListener { showManualSearchDialog() }
        mainPage.btnSaveLrc.setOnClickListener { saveCurrentLrc() }
        mainPage.btnLyricOffset.setOnClickListener { showOffsetDialog() }
    }

    private fun observeState() {
        controller.currentSong.observe(this) { song ->
            currentSong = song
            // 偏移按单曲保存：切到这首歌就用它自己的校准值。
            offsetMs = song?.let {
                com.yj.firefly.data.Preferences.lyricOffsetMs(this, it.id)
            } ?: 0L
            mainPage.playerTitle.text = song?.title ?: "未在播放"
            mainPage.playerArtist.text = song?.artist.orEmpty()
            val fullTitle = song?.let {
                listOf(it.title, it.artist).filter { s -> s.isNotEmpty() }.joinToString(" - ")
            }.orEmpty()
            fullPage.fullLyricTitle.text = fullTitle
            if (song != null) {
                AlbumArtLoader.load(
                    context = this,
                    imageView = mainPage.playerCover,
                    albumArtUri = song.albumArtUri,
                    audioUri = song.contentUri,
                    placeholderRes = R.drawable.ic_vinyl,
                    scope = lifecycleScope
                )
            }
            loadLyricsFor(song)
        }

        controller.isPlaying.observe(this, Observer { playing ->
            binding.btnPlayPause.setImageResource(
                if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            )
        })

        controller.repeatMode.observe(this) { mode -> updateRepeatIcon(mode) }

        controller.playbackPosition.observe(this) { pos ->
            val total = controller.duration.value ?: 0L
            binding.currentTime.text = formatDuration(pos)
            binding.totalTime.text = formatDuration(total)
            if (!userSeeking && total > 0) {
                binding.playerProgress.progress = (pos.toDouble() / total * 1000).toInt()
            }
            // 用最新进度刷新两页歌词高亮与跟随（应用歌词时间偏移）。
            if (mainLyricAdapter.itemCount > 0) {
                updateAllProgress(pos - offsetMs)
            }
        }
    }

    /** 加载当前歌曲本地歌词，按状态刷新界面。 */
    private fun loadLyricsFor(song: Song?) {
        // 取消上一首尚未完成的歌词加载，避免旧结果晚回来串到新歌上。
        lyricsJob?.cancel()
        // 切歌先清掉上一首残留歌词，避免短暂显示旧词。
        submitLyrics(emptyList(), true)
        if (song == null) {
            showStatus("未在播放", retryable = false)
            return
        }
        showStatus("歌词加载中…", retryable = false)
        lyricsJob = lifecycleScope.launch {
            when (val state = lyricsLoader.load(song)) {
                is LyricsState.Loading -> showStatus("歌词加载中…", retryable = false)
                is LyricsState.Ready -> {
                    if (currentSong?.id != song.id) return@launch
                    submitLyrics(state.result.lines, state.result.hasTiming)
                    currentRawText = state.rawText
                    mainPage.lyricStatus.visibility = android.view.View.GONE
                    fullPage.fullLyricStatus.visibility = android.view.View.GONE
                    mainPage.btnManualSearch.visibility = android.view.View.GONE
                    mainPage.btnSaveLrc.visibility = android.view.View.VISIBLE
                    retryable = false
                    // 回到当前进度定位高亮行（纯文本歌词不跟随）。
                    controller.playbackPosition.value?.let { updateAllProgress(it - offsetMs) }
                }
                is LyricsState.Empty -> {
                    if (currentSong?.id != song.id) return@launch
                    submitLyrics(emptyList(), true)
                    currentRawText = null
                    val hasPermission = lyricsLoader.directory().hasValidPermission()
                    showStatus(
                        if (hasPermission) "未找到可靠歌词" else "点击选择音乐/歌词文件夹",
                        retryable = !hasPermission
                    )
                    mainPage.btnManualSearch.visibility = android.view.View.VISIBLE
                    mainPage.btnSaveLrc.visibility = android.view.View.GONE
                }
                is LyricsState.Error -> {
                    if (currentSong?.id != song.id) return@launch
                    submitLyrics(emptyList(), true)
                    currentRawText = null
                    // 授权失效引导选目录；联网失败允许重试。
                    val needPickDir = !lyricsLoader.directory().hasValidPermission()
                    showStatus(
                        state.message,
                        retryable = true
                    )
                    mainPage.btnManualSearch.visibility = android.view.View.VISIBLE
                    mainPage.btnSaveLrc.visibility = android.view.View.GONE
                    if (needPickDir) pendingPickDir = true
                }
            }
        }
    }

    private var pendingPickDir = false

    private fun showStatus(text: String, retryable: Boolean) {
        this.retryable = retryable
        mainPage.lyricStatus.text = text
        mainPage.lyricStatus.visibility = android.view.View.VISIBLE
        fullPage.fullLyricStatus.text = text
        fullPage.fullLyricStatus.visibility = android.view.View.VISIBLE
    }

    private fun updateRepeatIcon(mode: Int) {
        val (text, desc) = when (mode) {
            PlayerController.MODE_SINGLE -> "单曲" to "单曲循环"
            PlayerController.MODE_SHUFFLE -> "随机" to "随机播放"
            else -> "列表" to "列表循环"
        }
        binding.btnRepeatMode.text = text
        binding.btnRepeatMode.contentDescription = desc
    }

    /** 歌词时间偏移校准：提前/延后 0.1 或 0.5 秒，或重置；仅作用于当前这首歌。 */
    private fun showOffsetDialog() {
        val song = currentSong ?: return
        val options = arrayOf("提前 0.1 秒", "延后 0.1 秒", "提前 0.5 秒", "延后 0.5 秒", "重置偏移")
        AlertDialog.Builder(this)
            .setTitle("歌词校准（当前 ${formatOffset(offsetMs)}）")
            .setItems(options) { _, which ->
                offsetMs = when (which) {
                    0 -> offsetMs - 100
                    1 -> offsetMs + 100
                    2 -> offsetMs - 500
                    3 -> offsetMs + 500
                    else -> 0L
                }
                com.yj.firefly.data.Preferences.setLyricOffsetMs(this, song.id, offsetMs)
                controller.playbackPosition.value?.let { updateAllProgress(it - offsetMs) }
                Toast.makeText(this, "歌词偏移：${formatOffset(offsetMs)}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun formatOffset(ms: Long): String {
        if (ms == 0L) return "0 秒"
        val sec = ms / 1000.0
        return String.format(Locale.getDefault(), "%+.1f 秒", sec)
    }

    /** 手动搜索：先输入标题/歌手，检索候选后让用户选择。 */
    private fun showManualSearchDialog() {
        val song = currentSong ?: return
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val titleInput = EditText(this).apply {
            setText(song.title)
            hint = "歌曲标题"
        }
        val artistInput = EditText(this).apply {
            setText(song.artist)
            hint = "歌手（可留空）"
        }
        container.addView(titleInput)
        container.addView(artistInput)

        AlertDialog.Builder(this)
            .setTitle("手动搜索歌词")
            .setView(container)
            .setPositiveButton("搜索") { _, _ ->
                val qTitle = titleInput.text.toString().trim()
                val qArtist = artistInput.text.toString().trim()
                if (qTitle.isEmpty()) {
                    Toast.makeText(this, "请填写歌曲标题", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                doManualSearch(qTitle, qArtist)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 执行手动检索并弹出候选列表。 */
    private fun doManualSearch(title: String, artist: String) {
        showStatus("正在联网搜索…", retryable = false)
        mainPage.btnManualSearch.visibility = android.view.View.GONE
        lifecycleScope.launch {
            val candidates = lyricsLoader.manualSearch(title, artist)
            if (candidates.isEmpty()) {
                showStatus("未搜到匹配歌词", retryable = true)
                mainPage.btnManualSearch.visibility = android.view.View.VISIBLE
                return@launch
            }
            showCandidateDialog(candidates)
        }
    }

    /** 候选歌词选择列表。 */
    private fun showCandidateDialog(candidates: List<LyricsCandidate>) {
        val labels = candidates.map { c ->
            val dur = c.durationMs?.let { formatDuration(it) } ?: "时长未知"
            val sub = listOf(c.artist, c.album).filter { !it.isNullOrEmpty() }.joinToString(" · ")
            "${c.title}\n${if (sub.isEmpty()) "" else "$sub · "}$dur · 置信度${c.score.toInt()}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择歌词（共 ${candidates.size} 条）")
            .setItems(labels) { _, which ->
                onCandidatePicked(candidates[which])
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 选中候选：先在当前页展示，再询问是否存到本地歌词文件夹。 */
    private fun onCandidatePicked(candidate: LyricsCandidate) {
        val song = currentSong ?: return
        val result = LrcParser.parse(candidate.lrcText.toByteArray(Charsets.UTF_8))
        submitLyrics(result.lines, result.hasTiming)
        currentRawText = candidate.lrcText
        mainPage.lyricStatus.visibility = android.view.View.GONE
        fullPage.fullLyricStatus.visibility = android.view.View.GONE
        mainPage.btnSaveLrc.visibility = android.view.View.VISIBLE
        retryable = false

        AlertDialog.Builder(this)
            .setTitle("已加载候选歌词")
            .setMessage("是否把这份歌词保存到本地歌词文件夹？")
            .setPositiveButton("保存到本地") { _, _ -> savePickedLrc(song, candidate.lrcText) }
            .setNegativeButton("仅本次使用", null)
            .show()
    }

    private fun savePickedLrc(song: Song, lrcText: String) {
        lifecycleScope.launch {
            val ok = lyricsLoader.saveLocalLrc(song, lrcText)
            Toast.makeText(
                this@PlayerActivity,
                if (ok) "已保存到本地歌词文件夹" else "保存失败：请先选择歌词文件夹",
                Toast.LENGTH_LONG
            ).show()
            if (ok) loadLyricsFor(song)
        }
    }

    /** 把当前已加载歌词保存到授权歌词目录；未授权先拉起目录选择。 */
    private fun saveCurrentLrc() {
        val song = currentSong ?: return
        val text = currentRawText
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, "暂无可保存的歌词", Toast.LENGTH_SHORT).show()
            return
        }
        if (!lyricsLoader.directory().hasValidPermission()) {
            pendingSaveAfterPick = true
            openTreePicker.launch(null)
            return
        }
        doSaveLrc(song, text)
    }

    private fun doSaveLrc(song: Song, lrcText: String) {
        lifecycleScope.launch {
            val ok = lyricsLoader.saveLocalLrc(song, lrcText)
            Toast.makeText(
                this@PlayerActivity,
                if (ok) "已保存到本地歌词文件夹" else "保存失败：请先选择歌词文件夹",
                Toast.LENGTH_LONG
            ).show()
            if (ok) loadLyricsFor(song)
        }
    }


    override fun onResume() {
        super.onResume()
        progressHandler.post(progressTick)
    }

    override fun onPause() {
        super.onPause()
        progressHandler.removeCallbacks(progressTick)
    }

    private fun formatDuration(ms: Long): String {
        if (ms <= 0) return "0:00"
        val minutes = TimeUnit.MILLISECONDS.toMinutes(ms)
        val seconds = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
        return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
    }
}
