package com.yj.firefly.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager

/**
 * 监听耳机拔出 / 音频断开（ACTION_AUDIO_BECOMING_NOISY），触发暂停。
 */
class BecomingNoisyReceiver(
    private val context: Context,
    private val onNoisy: () -> Unit
) : BroadcastReceiver() {

    private var registered = false

    fun register() {
        if (registered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        context.registerReceiver(this, filter)
        registered = true
    }

    fun unregister() {
        if (!registered) return
        context.unregisterReceiver(this)
        registered = false
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
            onNoisy()
        }
    }
}
