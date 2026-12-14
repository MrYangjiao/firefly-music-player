package com.yj.firefly.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.yj.firefly.data.AppLog
import com.yj.firefly.data.LyricsCacheRepository
import com.yj.firefly.data.LocalFolderRepository
import com.yj.firefly.data.Preferences
import com.yj.firefly.databinding.ActivitySettingsBinding
import com.yj.firefly.lyrics.LyricsDirectoryManager
import kotlinx.coroutines.launch

/**
 * 设置页：自动旋转、联网歌词开关、清除歌词缓存。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var cacheRepository: LyricsCacheRepository
    private lateinit var folderRepo: LocalFolderRepository
    private lateinit var lyricsDir: LyricsDirectoryManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Preferences.applyAccentTheme(this)
        Preferences.applySystemBars(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cacheRepository = LyricsCacheRepository(this)
        folderRepo = LocalFolderRepository(this)
        lyricsDir = LyricsDirectoryManager(this)

        binding.rowRemoveFolders.setOnClickListener { showFolderPicker() }
        binding.rowRemoveLyricsFolder.setOnClickListener { confirmClearLyricsFolder() }
        refreshFolderLabels()

        binding.switchOnlineLyrics.isChecked = Preferences.isOnlineLyrics(this)
        binding.switchOnlineLyrics.setOnCheckedChangeListener { _, checked ->
            Preferences.setOnlineLyrics(this, checked)
        }

        binding.rowClearCache.setOnClickListener { confirmClearCache() }

        binding.rowThemeMode.setOnClickListener { pickThemeMode() }
        binding.rowAccent.setOnClickListener { pickAccent() }
        binding.rowCrashLog.setOnClickListener { showCrashLog() }
        refreshThemeLabels()
        refreshCrashLabel()

        binding.btnBack.setOnClickListener { finish() }

        refreshCacheCount()
    }

    override fun onResume() {
        super.onResume()
        refreshCacheCount()
        refreshCrashLabel()
        refreshFolderLabels()
    }

    /** 刷新目录状态文字：歌单数量、歌词目录是否已配置。 */
    private fun refreshFolderLabels() {
        binding.textFolderCount.text = "${folderRepo.savedFolders().size} 个"
        binding.textLyricsFolderState.text = if (lyricsDir.hasValidPermission()) "已选" else "未选"
    }

    /** 列出已添加的歌单目录，点选后移除其配置（不删本地文件）。 */
    private fun showFolderPicker() {
        val folders = folderRepo.savedFolders()
        if (folders.isEmpty()) {
            Toast.makeText(this, "暂无已添加的歌单目录", Toast.LENGTH_SHORT).show()
            return
        }
        val names = folders.values.toTypedArray()
        val uris = folders.keys.toList()
        AlertDialog.Builder(this)
            .setTitle("移除歌单目录")
            .setItems(names) { _, which ->
                val uri = uris[which]
                AlertDialog.Builder(this)
                    .setMessage("确定移除目录「${names[which]}」的配置吗？本地文件不会删除。")
                    .setPositiveButton("移除") { _, _ ->
                        lifecycleScope.launch {
                            folderRepo.removeFolder(uri)
                            folderRepo.invalidateCache(uri)
                            Toast.makeText(this@SettingsActivity, "已移除歌单目录配置", Toast.LENGTH_SHORT).show()
                            refreshFolderLabels()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 清除歌词目录配置（不删本地歌词文件）。 */
    private fun confirmClearLyricsFolder() {
        if (!lyricsDir.hasValidPermission()) {
            Toast.makeText(this, "尚未配置歌词目录", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("确定移除歌词文件夹配置吗？本地歌词文件不会删除。")
            .setPositiveButton("移除") { _, _ ->
                lyricsDir.clearPermission()
                Toast.makeText(this, "已移除歌词目录配置", Toast.LENGTH_SHORT).show()
                refreshFolderLabels()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private val themeModeNames = arrayOf("跟随系统", "浅色", "深色")
    private val accentNames = arrayOf("红色", "蓝色", "绿色", "紫色", "橙色")

    private fun refreshThemeLabels() {
        binding.textThemeMode.text = themeModeNames[Preferences.themeMode(this).coerceIn(0, 2)]
        binding.textAccentName.text = accentNames[Preferences.accentIndex(this).coerceIn(0, 4)]
    }

    private fun pickThemeMode() {
        val current = Preferences.themeMode(this)
        AlertDialog.Builder(this)
            .setTitle("外观模式")
            .setSingleChoiceItems(themeModeNames, current) { dialog, which ->
                Preferences.setThemeMode(this, which)
                Preferences.applyNightMode(this)
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickAccent() {
        val current = Preferences.accentIndex(this)
        AlertDialog.Builder(this)
            .setTitle("强调色")
            .setSingleChoiceItems(accentNames, current) { dialog, which ->
                Preferences.setAccentIndex(this, which)
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showCrashLog() {
        val log = AppLog.readRecent(this)
        val scroll = android.widget.ScrollView(this)
        val tv = android.widget.TextView(this).apply {
            text = log
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(48, 32, 48, 32)
        }
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("崩溃日志")
            .setView(scroll)
            .setPositiveButton("复制") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Firefly 日志", log))
                Toast.makeText(this, "已复制日志", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("清空") { _, _ ->
                AppLog.clear(this)
                refreshCrashLabel()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun refreshCrashLabel() {
        val log = AppLog.readRecent(this)
        binding.textCrashLog.text = if (log.startsWith("暂无")) "无" else "有记录"
    }

    private fun refreshCacheCount() {
        lifecycleScope.launch {
            val count = cacheRepository.count()
            binding.textCacheCount.text = if (count > 0) "$count 条" else "空"
        }
    }

    private fun confirmClearCache() {
        AlertDialog.Builder(this)
            .setTitle("清除歌词缓存")
            .setMessage("确定删除全部已缓存的联网歌词吗？下次播放需重新匹配。")
            .setPositiveButton("清除") { _, _ ->
                lifecycleScope.launch {
                    cacheRepository.clear()
                    Toast.makeText(this@SettingsActivity, "歌词缓存已清除", Toast.LENGTH_SHORT).show()
                    refreshCacheCount()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
