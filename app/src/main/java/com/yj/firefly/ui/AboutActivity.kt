package com.yj.firefly.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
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
