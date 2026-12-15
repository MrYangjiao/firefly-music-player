package com.yj.firefly.data

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import com.yj.firefly.R

/**
 * 应用内轻量偏好读写。
 */
object Preferences {

    private const val PREFS = "firefly_prefs"
    private const val KEY_ONLINE_LYRICS = "online_lyrics"
    private const val KEY_LYRIC_OFFSET_PREFIX = "lyric_offset_"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACCENT = "accent_index"

    /** 强调色预设对应的主题样式。 */
    private val accentStyles = intArrayOf(
        R.style.Theme_Firefly_Accent0,
        R.style.Theme_Firefly_Accent1,
        R.style.Theme_Firefly_Accent2,
        R.style.Theme_Firefly_Accent3,
        R.style.Theme_Firefly_Accent4
    )

    /** 是否允许联网匹配歌词；默认开启。关闭后只用本地 LRC 与本地缓存。 */
    fun isOnlineLyrics(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONLINE_LYRICS, true)

    fun setOnlineLyrics(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ONLINE_LYRICS, enabled).apply()
    }

    /**
     * 单首歌的歌词时间偏移（毫秒）：正值表示歌词延后，负值表示提前；默认 0。
     * 偏移按歌曲 ID 单独保存，互不影响。
     */
    fun lyricOffsetMs(context: Context, songId: Long): Long =
        prefs(context).getLong(KEY_LYRIC_OFFSET_PREFIX + songId, 0L)

    fun setLyricOffsetMs(context: Context, songId: Long, offsetMs: Long) {
        val key = KEY_LYRIC_OFFSET_PREFIX + songId
        prefs(context).edit().apply {
            // 归零即视为未校准，删除该首条目，避免残留 0。
            if (offsetMs == 0L) remove(key) else putLong(key, offsetMs)
        }.apply()
    }

    /** 外观模式：0 跟随系统，1 浅色，2 深色。 */
    fun themeMode(context: Context): Int = prefs(context).getInt(KEY_THEME_MODE, 0)

    fun setThemeMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode).apply()
    }

    /** 强调色预设索引：0~4。 */
    fun accentIndex(context: Context): Int = prefs(context).getInt(KEY_ACCENT, 0)

    fun setAccentIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_ACCENT, index).apply()
    }

    /** 按外观偏好设置全局夜间模式。应在 Application 启动时调用。 */
    fun applyNightMode(context: Context) {
        val mode = when (themeMode(context)) {
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            2 -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    /** 按强调色偏好覆盖当前 Activity 主题，需在 setContentView 之前调用。 */
    fun applyAccentTheme(activity: Activity) {
        val idx = accentIndex(activity).coerceIn(0, accentStyles.lastIndex)
        activity.setTheme(accentStyles[idx])
    }

    /**
     * 状态栏适配：让页面内容自动避开状态栏（不盖住时间/电量），
     * 并按当前深浅模式切换状态栏图标颜色——浅色背景用深色图标，深色背景用浅色图标。
     */
    fun applySystemBars(activity: Activity) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !isNight
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
