package com.yj.firefly

import android.app.Application
import android.util.Log
import com.yj.firefly.data.AppLog
import com.yj.firefly.player.PlayerController

/**
 * 应用入口：持有全局唯一的播放器控制器，连接后台播放服务。
 */
class FireflyApp : Application() {

    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()
        com.yj.firefly.data.Preferences.applyNightMode(this)
        installCrashLogger()
        playerController = PlayerController(this)
        playerController.connect()
    }

    /** 兜底：未捕获异常记录到本地日志文件，便于在设置页查看并截图反馈。 */
    private fun installCrashLogger() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                AppLog.recordCrash(this, throwable, "未捕获崩溃")
                Log.e("FireflyCrash", "未捕获异常已记录", throwable)
            } catch (_: Exception) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
