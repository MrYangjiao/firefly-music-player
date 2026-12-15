package com.yj.firefly.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.yj.firefly.R
import com.yj.firefly.data.Preferences
import com.yj.firefly.databinding.ActivityAboutBinding

/**
 * 关于页：应用信息、版本号、隐私说明与开源致谢。
 */
class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Preferences.applyAccentTheme(this)
        Preferences.applySystemBars(this)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.aboutVersion.text = "版本 ${versionName()}"
        binding.btnContact.setOnClickListener { showQrDialog() }
        renderChangelog()
    }

    /** 单条版本记录：版本号 + 变更点列表（最新在上）。 */
    private data class Change(val version: String, val notes: List<String>)

    private val changelog = listOf(
        Change("v0.5.3", listOf(
            "关于页新增版本更新记录"
        )),
        Change("v0.5.2", listOf(
            "歌词时间偏移按单曲独立保存，不同歌曲互不影响"
        )),
        Change("v0.5.1", listOf(
            "重启后恢复播放队列、当前歌曲、播放进度与播放模式",
            "点击歌词跳转到对应播放位置",
            "播放记录长期保存，支持一键清空",
            "优化播放器连接失败兜底、移除歌单时清理索引、无封面重复读取"
        )),
        Change("v0.5.0", listOf(
            "首页迷你播放条常驻，重启回到上次歌曲",
            "歌曲扫描缓存与启动速度优化"
        )),
        Change("v0.4", listOf(
            "本地与联网歌词匹配、置信度打分与版本去重",
            "音频标签文件级写入，带备份与回滚校验",
            "歌曲扫描并发限流、任务取消与异常处理",
            "深浅色主题、强调色、全屏歌词页、标签拖拽排序等界面打磨"
        )),
        Change("v0.1 – v0.3", listOf(
            "曲库浏览、后台播放与通知栏控制",
            "LRC 解析、歌词目录授权、逐行高亮与本地缓存"
        ))
    )

    /** 在更新记录卡片中按版本渲染条目。 */
    private fun renderChangelog() {
        val container = binding.aboutChangelog
        val density = resources.displayMetrics.density
        changelog.forEachIndexed { index, change ->
            val title = TextView(this).apply {
                text = change.version
                setTextColor(getColor(R.color.text_primary))
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                if (index > 0) setPadding(0, (12 * density).toInt(), 0, 0)
            }
            container.addView(title)
            change.notes.forEach { note ->
                val line = TextView(this).apply {
                    text = "• $note"
                    setTextColor(getColor(R.color.text_secondary))
                    textSize = 13f
                    setLineSpacing((4 * density).toFloat(), 1f)
                    setPadding(0, (4 * density).toInt(), 0, 0)
                }
                container.addView(line)
            }
        }
    }

    /** 弹出微信二维码。 */
    private fun showQrDialog() {
        val qrImage = ImageView(this).apply {
            val width = (240 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.wechat_qrcode)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(qrImage)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.about_contact_action)
            .setView(container)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "未知"
    } catch (e: Exception) {
        "未知"
    }
}
