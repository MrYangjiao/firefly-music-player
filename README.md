# Firefly

一款本地 Android 音乐播放器，基于 Kotlin + Media3，支持本地与联网歌词匹配、后台播放、播放队列与历史持久化。

## 功能

- **本地曲库**：按自选文件夹扫描本机音频，多标签页浏览，标签长按拖拽排序。
- **后台播放**：Media3 ExoPlayer + MediaSessionService，通知栏与媒体按键控制，耳机/蓝牙断开自动暂停。
- **播放模式**：列表循环、单曲循环、随机播放；播放队列、当前曲目、播放进度与模式在退出/被回收后重启恢复。
- **歌词**：
  - 本地 LRC 文件目录授权与自动匹配，逐行高亮、点击歌词跳转对应位置、时间偏移校准。
  - 联网检索（Lrclib、lrc.cx），结果经置信度打分排序；可开关联网、清除缓存、手动下载保存到本地。
  - 联网歌词与本地歌词存入 Room 缓存。
- **历史记录**：最近播放长期保存，可一键清空。
- **音频标签**：文件级读写 MP3/FLAC 标题、艺术家（jaudiotagger），写回前备份与回滚校验。
- **其他**：睡眠定时、深浅色主题、竖屏锁定、无封面黑胶占位。

## 技术栈

| 模块 | 版本 / 说明 |
| --- | --- |
| 语言 | Kotlin（AGP 9.0.1 内置 Kotlin 2.2.10） |
| 构建 | Gradle 9.1.0，KSP，ViewBinding |
| 播放器 | AndroidX Media3 ExoPlayer / Session 1.4.1 |
| 数据库 | Room 2.7.1 |
| 协程 | kotlinx-coroutines-android 1.9.0 |
| 标签读写 | jaudiotagger 2.3.14 |
| 最低 / 目标 SDK | minSdk 29 / targetSdk 35，compileSdk 35 |
| JDK | 17 |

## 构建

1. 安装 JDK 17 与 Android SDK（compileSdk 35）。
2. （可选）在工程根目录新建 `local.properties`，写入 SDK 路径：
   ```properties
   sdk.dir=D:\\Android\\Sdk
   ```
3. 命令行构建 Debug APK：
   ```bash
   gradlew assembleDebug
   ```
   产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 目录结构

```
app/src/main/java/com/yj/firefly/
├── FireflyApp.kt            # Application，持有 PlayerController
├── data/                    # 持久化：Room、歌曲索引、历史/队列/偏好存储
├── player/                  # 播放器控制、后台服务、降噪接收器
├── lyrics/                  # LRC 解析、音源、打分、目录管理
└── ui/                      # 主页、播放页、设置、关于与适配器
```

## 隐私说明

开启「联网匹配歌词」时，歌曲标题与歌手会发送给第三方歌词源（Lrclib、lrc.cx）用于检索；关闭联网开关后不再发起任何网络请求。应用不收集、不上传本机音频文件。

## 致谢

- [AndroidX / Media3](https://developer.android.com/media/media3)
- [jaudiotagger](https://github.com/Adoni/jaudiotagger)
- [Lrclib](https://lrclib.net)、[lrc.cx](https://api.lrc.cx)
