package com.yj.firefly.lyrics

import java.util.Locale

/**
 * 歌曲元数据清洗。
 *
 * 这批下载音频常见问题：标题里混入了歌手、比特率（.320/.128）、混音/Live/翻唱等版本标记；
 * 歌手字段本身可能是 `<unknown>`。联网搜歌词前先清洗，避免用被污染的标题误配到别的版本或别的歌。
 */
object MetaCleaner {

    /** 括号内的版本/混音/Live/feat 备注。 */
    private val BRACKET_NOTE = Regex("""\s*[\(\[][^()\[\]]*[\)\]]\s*""")

    /** 比特率/采样率/来源后缀，如 `.320`、`.128`、`.320kbps`。 */
    private val BITRATE_SUFFIX = Regex("""[.\s]?(320|128|256|192|kbps|mp3|m4a)\s*$""", RegexOption.IGNORE_CASE)

    /** 文件名里的分隔符：` - ` 或紧贴的 `-`（两侧为字母/数字/汉字或括号）。 */
    private val DASH = Regex("""\s+-\s+|(?<=[A-Za-z0-9\u4e00-\u9fa5\)])-(?=[A-Za-z0-9\u4e00-\u9fa5\(])""")

    /**
     * 清洗标题：剥离末尾歌手/版本片段、括号备注、比特率后缀。
     *
     * 顺序很重要：先按分隔符切开去掉末尾歌手/版本片段，再清括号和后缀，避免去括号后残留连接符。
     */
    fun cleanTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var t = raw.trim()

        // 1. 去掉末尾 "-歌手" / "-版本" 片段（文件名常写成 `歌名-歌手`）。
        val parts = DASH.split(t)
        if (parts.size > 1) {
            t = parts.dropLast(1).joinToString(" - ").trim()
        }

        // 2. 去掉括号内版本备注（混音、Live、feat、Acoustic 等），避免括号残留。
        t = BRACKET_NOTE.replace(t, " ")

        // 3. 把残留连接符归一为空格，避免留下孤立 "-"。
        t = t.replace(DASH, " ")

        // 4. 去掉末尾比特率/来源后缀。
        t = BITRATE_SUFFIX.replace(t, "")

        // 5. 收尾：压缩空格、去掉残留分隔符。
        t = t.replace(Regex("""\s+"""), " ").trim()
        t = t.trim('-', ' ', '·', '.')
        return t
    }

    /** 清洗歌手：忽略 `<unknown>` / 未知歌手占位符。 */
    fun cleanArtist(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val a = raw.trim()
        if (a.equals("<unknown>", true) || a.equals("unknown", true) || a.isEmpty()) return ""
        return a
    }

    /** 规范化用于打分比较：小写、去空格、去括号注释。 */
    fun normalize(raw: String): String {
        return raw
            .replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), "")
            .lowercase(Locale.getDefault())
            .replace(Regex("""\s+"""), "")
            .trim()
    }
}
