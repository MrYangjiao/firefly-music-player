package com.yj.firefly.player

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.yj.firefly.ui.MainActivity

/**
 * 后台播放服务：Media3 托管 ExoPlayer 与媒体会话。
 * 负责音频焦点、耳机拔出暂停；通知栏/锁屏控制由 MediaSession 标准能力提供。
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var audioManager: AudioManager

    /** 耳机拔出等音频 becoming noisy 监听 */
    private var noisyReceiver: BecomingNoisyReceiver? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .build()

        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.e("FireflyPlayer", "服务侧播放错误: ${error.message ?: error.errorCodeName}", error)
            }
        })

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()

        noisyReceiver = BecomingNoisyReceiver(this) {
            player.pause()
        }
        noisyReceiver?.register()
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        noisyReceiver?.unregister()
        noisyReceiver = null
        mediaSession?.release()
        mediaSession = null
        player.release()
        super.onDestroy()
    }
}
