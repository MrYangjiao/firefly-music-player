package com.yj.firefly.data

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地日志记录：保存未捕获崩溃与关键异常的摘要，供在设置页查看并截图反馈。
 *
 * 文件位于应用私有目录 filesDir/crash_log.txt，只在本应用内读取，不上传。
 */
object AppLog {

    private const val FILE_NAME = "crash_log.txt"
    /** 保留的最近内容上限，避免文件无限增长。 */
    private const val MAX_CHARS = 20_000
    /** 单次堆栈截取长度。 */
    private const val STACK_LIMIT = 4_000

    /** 记录一次崩溃或异常：追加到文件最前面，新记录在前。 */
    fun recordCrash(context: Context, throwable: Throwable, tag: String = "崩溃") {
        try {
            val file = File(context.filesDir, FILE_NAME)
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val entry = buildString {
                append("===== ").append(tag).append(" ").append(time).append(" =====\n")
                append(throwable.javaClass.name).append(": ")
                append(throwable.message ?: "无消息").append("\n")
                append(sw.toString().take(STACK_LIMIT)).append("\n\n")
            }
            val previous = if (file.exists()) file.readText() else ""
            file.writeText(entry + previous.take(MAX_CHARS))
        } catch (_: Exception) {
            // 写日志本身失败时静默，避免二次崩溃。
        }
    }

    /** 读取最近日志内容，供界面展示。 */
    fun readRecent(context: Context): String {
        return try {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) "暂无崩溃或异常记录。" else file.readText()
        } catch (e: Exception) {
            "读取日志失败：${e.message ?: "未知错误"}"
        }
    }

    /** 清空日志。 */
    fun clear(context: Context) {
        try {
            File(context.filesDir, FILE_NAME).delete()
        } catch (_: Exception) {
        }
    }
}
