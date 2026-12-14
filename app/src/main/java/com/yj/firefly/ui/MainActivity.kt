package com.yj.firefly.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yj.firefly.FireflyApp
import com.yj.firefly.R
import com.yj.firefly.data.Song
import com.yj.firefly.data.LocalFolderRepository
import com.yj.firefly.data.SongIndexRepository
import com.yj.firefly.databinding.ActivityMainBinding
import com.yj.firefly.lyrics.LyricsDirectoryManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 主界面：手动选择本地音乐文件夹，顶部标签切换目录，下方搜索过滤歌曲列表。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var folderRepo: LocalFolderRepository
    private lateinit var indexRepo: SongIndexRepository
    private lateinit var pagerAdapter: FolderPagerAdapter
    private lateinit var tabAdapter: FolderTabAdapter

    /** 已添加目录标签，顺序与保存一致；下标即目录下标。 */
    private val folderLabels = mutableListOf<String>()
    private var activeFolderIndex = 0

    /** 各目录下的歌曲，与 folderLabels 一一对应。 */
    private val songsByFolder = mutableMapOf<Int, List<Song>>()

    /** 各目录的持久化 Uri 字符串，下标与目录一致，用于顺序持久化。 */
    private val folderUris = mutableListOf<String>()

    /** 当前目录加载任务；重新加载时取消上一次未完成的任务，避免并发填充导致标签/列表叠加。 */
    private var reloadJob: Job? = null

    /** 睡眠定时：剩余分钟，0 表示未开启。 */
    private var sleepMinutes = 0
    private val sleepHandler = Handler(Looper.getMainLooper())
    private val sleepRunnable = Runnable {
        (application as FireflyApp).playerController.pause()
        cancelSleepTimer()
        Toast.makeText(this, "睡眠定时已到，已暂停播放", Toast.LENGTH_SHORT).show()
    }

    /** SAF 选目录回调：持久化授权并加载该目录歌曲。 */
    private val openTreePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri ?: return@registerForActivityResult
        val name = folderRepo.displayNameOf(treeUri)
        folderRepo.addFolder(treeUri, name)
        reloadFolders()
        Toast.makeText(this, "已添加文件夹：$name", Toast.LENGTH_SHORT).show()
    }

    /** 歌词目录授权管理器（懒加载：Activity 构造期 Context 尚未绑定）。 */
    private val lyricsDirManager: LyricsDirectoryManager by lazy { LyricsDirectoryManager(this) }

    /** SAF 选歌词目录回调：持久化歌词目录授权。 */
    private val lyricsTreePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri ?: return@registerForActivityResult
        val ok = lyricsDirManager.persistPermission(treeUri)
        Toast.makeText(
            this,
            if (ok) "歌词文件夹已保存" else "授权失败，请重试",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.yj.firefly.data.Preferences.applyAccentTheme(this)
        com.yj.firefly.data.Preferences.applySystemBars(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        folderRepo = LocalFolderRepository(this)
        indexRepo = SongIndexRepository(this)
        pagerAdapter = FolderPagerAdapter(
            scope = lifecycleScope,
            onSongClick = { song -> onSongClicked(song) },
            onSongLongClick = { song -> showSongActions(song) },
            onItemMoved = { page, from, to -> onSongMoved(page, from, to) }
        )
        setupTabs()

        val controller = (application as FireflyApp).playerController
        controller.currentSong.observe(this) { song ->
            // 迷你条常驻首页底部，无歌曲时显示占位，不隐藏整条。
            binding.miniBar.visibility = android.view.View.VISIBLE
            if (song == null) {
                binding.miniTitle.text = "未播放"
                binding.miniArtist.text = ""
                binding.miniCover.setImageResource(R.drawable.ic_vinyl)
            } else {
                binding.miniTitle.text = song.title
                binding.miniArtist.text = song.artist
                AlbumArtLoader.load(
                    context = this,
                    imageView = binding.miniCover,
                    albumArtUri = song.albumArtUri,
                    audioUri = song.contentUri,
                    placeholderRes = R.drawable.ic_vinyl,
                    scope = lifecycleScope
                )
            }
        }
        controller.isPlaying.observe(this) { playing ->
            binding.btnMiniPlay.setImageResource(
                if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            )
        }
        binding.btnMiniPlay.setOnClickListener { controller.playPause() }
        binding.btnMiniPrev.setOnClickListener { controller.previous() }
        binding.btnMiniNext.setOnClickListener { controller.next() }
        binding.btnMiniQueue.setOnClickListener { showQueueDialog(controller) }
        binding.miniBar.setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java))
        }

        binding.songPager.adapter = pagerAdapter
        binding.songPager.registerOnPageChangeCallback(object :
            androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                activeFolderIndex = position
                refreshChips()
            }
        })

        binding.btnMenu.setOnClickListener { binding.drawerLayout.openDrawer(binding.navView) }
        binding.navView.setNavigationItemSelectedListener { item ->
            binding.drawerLayout.closeDrawer(binding.navView)
            when (item.itemId) {
                R.id.nav_add_folder -> openTreePicker.launch(null)
                R.id.nav_add_lyrics_folder -> lyricsTreePicker.launch(null)
                R.id.nav_sleep_timer -> showSleepTimerDialog()
                R.id.nav_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.nav_about -> startActivity(Intent(this, AboutActivity::class.java))
            }
            true
        }

        binding.btnSearch.setOnClickListener { toggleSearch() }

        binding.searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // 返回键：搜索框展开时先收起，再退出页面
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.searchBar.visibility == View.VISIBLE) {
                    collapseSearch()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    /** 点放大镜：展开搜索框并弹出键盘；再次点收起并清空过滤。 */
    private fun toggleSearch() {
        if (binding.searchBar.visibility == View.VISIBLE) collapseSearch() else expandSearch()
    }

    private fun expandSearch() {
        binding.searchBar.visibility = View.VISIBLE
        binding.searchBox.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(binding.searchBox, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun collapseSearch() {
        binding.searchBox.setText("")
        binding.searchBar.visibility = View.GONE
        binding.searchBox.clearFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.searchBox.windowToken, 0)
    }

    /**
     * 两阶段加载：
     * 阶段一先用本地索引快速填充标签与上次列表并上屏；
     * 阶段二后台逐目录校准元数据，当前选中目录优先，其余逐个补齐增量刷新。
     */
    private fun reloadFolders() {
        reloadJob?.cancel()
        reloadJob = lifecycleScope.launch {
            folderRepo.ensurePermissions()
            val folders = folderRepo.savedFolders()

            folderLabels.clear()
            songsByFolder.clear()
            folderUris.clear()
            folders.forEach { (uri, name) ->
                folderLabels.add(name)
                folderUris.add(uri.toString())
            }
            if (activeFolderIndex >= folderLabels.size) activeFolderIndex = 0

            // 阶段一：本地索引快速填充。
            folders.entries.forEachIndexed { index, (uri, _) ->
                val cached = indexRepo.songsForFolder(uri.toString())
                songsByFolder[index] = com.yj.firefly.data.OrderStore.applyOrder(
                    cached,
                    com.yj.firefly.data.OrderStore.orderedIds(this@MainActivity, uri.toString())
                )
            }
            pagerAdapter.ensurePages(folderLabels.size)
            refreshChips()
            applyFilter(binding.searchBox.text?.toString().orEmpty())

            // 阶段二：后台校准，当前目录优先，其余目录随后逐个补齐。
            val orderedUris = folders.keys.toMutableList()
            if (activeFolderIndex in orderedUris.indices) {
                orderedUris.add(0, orderedUris.removeAt(activeFolderIndex))
            }
            for (uri in orderedUris) {
                ensureActive()
                val index = folderUris.indexOf(uri.toString())
                if (index < 0) continue
                val fresh = folderRepo.songsInFolder(uri)
                val ordered = com.yj.firefly.data.OrderStore.applyOrder(
                    fresh,
                    com.yj.firefly.data.OrderStore.orderedIds(this@MainActivity, uri.toString())
                )
                songsByFolder[index] = ordered
                pagerAdapter.setPage(index, ordered)
                if (index == activeFolderIndex) {
                    applyFilter(binding.searchBox.text?.toString().orEmpty())
                }
            }
        }
    }

    /** 点标签：翻到对应目录页。 */
    private fun switchFolder(index: Int) {
        binding.songPager.setCurrentItem(index, true)
    }

    /** 初始化顶部目录标签：横向列表 + 长按左右拖拽排序。 */
    private fun setupTabs() {
        tabAdapter = FolderTabAdapter(
            onClick = { switchFolder(it) },
            onItemMoved = { from, to -> moveFolder(from, to) },
            onDragEnd = { persistFolderOrder() }
        )
        binding.folderTabs.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.folderTabs.adapter = tabAdapter

        val callback = object : ItemTouchHelper.Callback() {
            override fun isLongPressDragEnabled() = true
            override fun isItemViewSwipeEnabled() = false

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) = makeMovementFlags(ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0)

            override fun onMove(
                recyclerView: RecyclerView,
                from: RecyclerView.ViewHolder,
                to: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = from.bindingAdapterPosition
                val toPos = to.bindingAdapterPosition
                tabAdapter.notifyItemMoved(fromPos, toPos)
                tabAdapter.dispatchMoved(fromPos, toPos)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                tabAdapter.dispatchDragEnd()
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(binding.folderTabs)
    }

    /** 拖拽中：同步内存里标签、Uri、歌曲列表的顺序，并刷新分页。 */
    private fun moveFolder(from: Int, to: Int) {
        if (from !in folderLabels.indices || to !in folderLabels.indices) return
        folderLabels.add(to, folderLabels.removeAt(from))
        folderUris.add(to, folderUris.removeAt(from))
        val movedSongs = songsByFolder.remove(from) ?: emptyList()
        songsByFolder[to] = movedSongs
        // songsByFolder 以连续下标为键，重排后重建，避免键错位。
        val rebuilt = folderLabels.indices.associateWith { songsByFolder[it].orEmpty() }
        songsByFolder.clear()
        songsByFolder.putAll(rebuilt)
        pagerAdapter.submit(songsByFolder.values.toList())
        binding.songPager.setCurrentItem(activeFolderIndex, false)
    }

    /** 拖拽松手：把目录顺序落盘到本地偏好。 */
    private fun persistFolderOrder() {
        val uris = folderUris.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        folderRepo.reorder(uris)
    }

    /** 重建顶部目录标签。 */
    private fun refreshChips() {
        tabAdapter.submit(folderLabels, activeFolderIndex)
        binding.folderTabs.post {
            binding.folderTabs.smoothScrollToPosition(activeFolderIndex)
        }
    }

    /** 按当前目录 + 搜索词过滤，刷新当前页。 */
    private fun applyFilter(query: String) {
        val q = query.trim().lowercase(Locale.getDefault())
        val base = songsByFolder[activeFolderIndex].orEmpty()
        val filtered = if (q.isEmpty()) {
            base
        } else {
            base.filter {
                it.title.lowercase(Locale.getDefault()).contains(q) ||
                    it.artist.lowercase(Locale.getDefault()).contains(q)
            }
        }
        pagerAdapter.showPage(activeFolderIndex, filtered)
        val allEmpty = songsByFolder.values.all { it.isEmpty() }
        binding.emptyHint.visibility = if (allEmpty) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun onSongClicked(song: Song) {
        val controller = (application as FireflyApp).playerController
        val currentList = songsByFolder[activeFolderIndex].orEmpty()
        val startIndex = currentList.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        controller.playQueue(currentList, startIndex)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    /** 拖拽结束：更新内存顺序并持久化到本地。 */
    private fun onSongMoved(page: Int, from: Int, to: Int) {
        val list = songsByFolder[page]?.toMutableList() ?: return
        if (from !in list.indices || to !in list.indices) return
        val item = list.removeAt(from)
        list.add(to, item)
        songsByFolder[page] = list
        val uri = folderUris.getOrNull(page) ?: return
        com.yj.firefly.data.OrderStore.saveOrder(this, uri, list.map { it.id })
    }

    /** 标签改写成功后，刷新内存列表、播放队列与迷你条显示，无需重启应用。 */
    private fun applySongRefreshed(updated: Song) {
        songsByFolder.forEach { (k, list) ->
            val idx = list.indexOfFirst { it.id == updated.id }
            if (idx >= 0) songsByFolder[k] = list.toMutableList().apply { set(idx, updated) }
        }
        pagerAdapter.showPage(activeFolderIndex, songsByFolder[activeFolderIndex].orEmpty())
        (application as FireflyApp).playerController.replaceQueueSong(updated)
        // 标签已改写，清掉旧扫描缓存与本地索引，下次重扫重新读取文件元数据。
        folderRepo.invalidateCache()
        lifecycleScope.launch { indexRepo.deleteByUri(updated.contentUri.toString()) }
    }

    /** 通过系统分享发送音频文件。 */
    private fun shareSong(song: Song) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, song.contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "分享歌曲"))
    }

    /** 长按歌曲弹出操作菜单。 */
    private fun showSongActions(song: Song) {
        val options = arrayOf("修改标签", "分享")
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditTagsDialog(song)
                    1 -> shareSong(song)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 编辑标题/歌手：直接改写音频文件标签并覆写回原文件。 */
    private fun showEditTagsDialog(song: Song) {
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val titleInput = android.widget.EditText(this).apply {
            setText(song.title)
            hint = "歌曲标题"
        }
        val artistInput = android.widget.EditText(this).apply {
            setText(song.artist)
            hint = "歌手（可留空）"
        }
        container.addView(titleInput)
        container.addView(artistInput)

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("编辑标题 / 歌手")
            .setView(container)
            .setPositiveButton("保存") { _, _ ->
                val newTitle = titleInput.text.toString().trim()
                val newArtist = artistInput.text.toString().trim()
                lifecycleScope.launch {
                    try {
                        com.yj.firefly.data.TagWriter.writeTags(
                            this@MainActivity, song.contentUri, newTitle, newArtist
                        )
                        val refreshed = folderRepo.readMeta(song.contentUri, song.title)
                            ?: song.override(newTitle, newArtist)
                        applySongRefreshed(refreshed)
                        Toast.makeText(this@MainActivity, "已写入文件标签", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "写入失败：${e.message ?: "未知错误"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNeutralButton("恢复原始标签") { _, _ ->
                lifecycleScope.launch {
                    try {
                        com.yj.firefly.data.TagWriter.writeTags(
                            this@MainActivity, song.contentUri, song.title, song.artist
                        )
                        applySongRefreshed(song)
                        Toast.makeText(this@MainActivity, "已恢复原始标签", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "恢复失败：${e.message ?: "未知错误"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 弹出最近播放历史（按播放时间倒序），点选直接切歌。 */
    private fun showQueueDialog(controller: com.yj.firefly.player.PlayerController) {
        val history = controller.historySnapshot()
        if (history.isEmpty()) {
            Toast.makeText(this, "暂无最近播放", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = history.map { "${it.title} - ${it.artist}" }.toTypedArray()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.history_title))
            .setItems(labels) { _, which -> controller.playSong(history[which]) }
            .setNeutralButton("清空记录") { _, _ ->
                controller.clearHistory()
                Toast.makeText(this, "已清空播放记录", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 睡眠定时选择：15/30/60 分钟后暂停，可关闭。 */
    private fun showSleepTimerDialog() {
        val options = if (sleepMinutes > 0) {
            arrayOf("关闭定时", "15 分钟后暂停", "30 分钟后暂停", "60 分钟后暂停")
        } else {
            arrayOf("15 分钟后暂停", "30 分钟后暂停", "60 分钟后暂停")
        }
        AlertDialog.Builder(this)
            .setTitle("睡眠定时")
            .setItems(options) { _, which ->
                if (sleepMinutes > 0) {
                    when (which) {
                        0 -> cancelSleepTimer()
                        1 -> startSleepTimer(15)
                        2 -> startSleepTimer(30)
                        3 -> startSleepTimer(60)
                    }
                } else {
                    when (which) {
                        0 -> startSleepTimer(15)
                        1 -> startSleepTimer(30)
                        2 -> startSleepTimer(60)
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun startSleepTimer(minutes: Int) {
        sleepHandler.removeCallbacks(sleepRunnable)
        sleepMinutes = minutes
        sleepHandler.postDelayed(sleepRunnable, minutes * 60_000L)
        Toast.makeText(this, "$minutes 分钟后暂停", Toast.LENGTH_SHORT).show()
    }

    private fun cancelSleepTimer() {
        sleepHandler.removeCallbacks(sleepRunnable)
        sleepMinutes = 0
        Toast.makeText(this, "已关闭睡眠定时", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        // 从设置页等返回后，重新读取目录配置，使已移除的目录标签/列表同步失效。
        reloadFolders()
    }

    override fun onDestroy() {
        super.onDestroy()
        sleepHandler.removeCallbacks(sleepRunnable)
    }
}
