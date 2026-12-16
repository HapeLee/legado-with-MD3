package io.legado.app.domain.model.readaloud

/**
 * 纠音表：把正文里的「原词」替换成用户写下的「读法」，只作用于送进引擎的那份文本。
 *
 * 为什么不做进 [io.legado.app.feature.reader.core.readaloud.sanitizeForSpeech]：
 * 那个函数是「等长替换」的硬约束（`chapterPosition` 是游标与高亮的唯一坐标），
 * 而读法通常比原词长（多音字一个音节写两三个字、外文缩写写中文谐音），
 * 一旦在那里改长度，整章的游标都会错位。所以纠音放在 [io.legado.app.feature.reader.core.readaloud.readAloudSpeechText]，
 * 也就是「朗读单元 → 引擎」的最后一步，改的是一份一次性副本。
 *
 * 存储形态：`Set<String>`，每条 `原词<TAB>读法`。放 prefs 而不是建表，是为了跟着
 * `config.xml` 进备份（切片 13 的口径：只写不读、读完没有出口的配置都是死数据）。
 */
object PronunciationLexicon {

    /** 编译规则；条目或匹配口径变化时必须跟着改，缓存与测试都以它为准。 */
    const val VERSION = "pronunciation-lexicon-v1"

    /** 原词与读法的分隔符。用制表符而不是 `=`，避免原词里带等号时被切开。 */
    const val SEPARATOR = '\t'

    @Volatile
    private var compiled: List<Rule> = emptyList()

    @Volatile
    private var loadedSignature: Int = 0

    @Volatile
    private var loaded: Boolean = false

    /** 见 [update]：每次重编译刷新。 */
    @Volatile
    private var currentFingerprint: String = ""

    /**
     * 当前生效规则的指纹，空规则表返回空串。
     *
     * 纠音只改送读文本，音频字节随规则内容变化，所以缓存键必须包含它；
     * 不能只带 [VERSION]——那条常量只在算法升级时手动改，用户改一条多音字规则不会动。
     * 空表返回空串是为了保持未配置纠音时的旧缓存文件名不变。
     */
    val fingerprint: String get() = currentFingerprint

    /** 当前生效的规则条数，供设置页回显。 */
    val ruleCount: Int get() = compiled.size

    /**
     * 装载规则。调用点：设置仓库的读取入口（[io.legado.app.data.repository.ReadAloudSettingsRepository]）。
     * 传入的是 prefs 里的原始集合，解析失败的条目直接丢弃，不抛异常。
     *
     * `currentSettings` 是高频 getter，这里按集合签名短路，集合没变就不重复编译。
     */
    fun update(entries: Set<String>) {
        val signature = entries.hashCode()
        if (loaded && signature == loadedSignature) return
        compiled = compile(entries)
        currentFingerprint = fingerprintOf(compiled)
        loadedSignature = signature
        loaded = true
    }

    private fun fingerprintOf(rules: List<Rule>): String {
        if (rules.isEmpty()) return ""
        val digest = java.security.MessageDigest.getInstance("MD5")
        digest.update(VERSION.toByteArray(Charsets.UTF_8))
        rules.forEach { rule ->
            digest.update(0.toByte())
            digest.update(rule.from.toByteArray(Charsets.UTF_8))
            digest.update(1.toByte())
            digest.update(rule.to.toByteArray(Charsets.UTF_8))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 纯函数版本，便于单测与「先编译后装载」的调用方。 */
    fun compile(entries: Set<String>): List<Rule> =
        entries.mapNotNull { Rule.parse(it) }
            // 长词优先：「重播」与「重」同时存在时，先匹到更长的那个
            .sortedWith(compareByDescending<Rule> { it.from.length }.thenBy { it.from })

    /**
     * 替换。单趟扫描源串，某个位置命中哪条规则就整体吐出读法，
     * 已吐出的读法不再参与后续匹配（否则「读法里含原词」会递归替换）。
     */
    fun replace(text: String): String {
        val rules = compiled
        if (rules.isEmpty() || text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val hit = rules.firstOrNull { rule ->
                text.regionMatches(index, rule.from, 0, rule.from.length)
            }
            if (hit == null) {
                out.append(text[index])
                index++
            } else {
                out.append(hit.to)
                index += hit.from.length
            }
        }
        return out.toString()
    }

    /** 一条纠音规则。 */
    data class Rule(val from: String, val to: String) {

        companion object {

            fun parse(raw: String): Rule? {
                // 不能先 trim 整串：读法为空（「这个词别念」）时条目形如「原词<TAB>」，
                // trim 会把末尾的 Tab 一起吃掉，条目就被整条丢掉了
                val cut = raw.indexOf(SEPARATOR)
                if (cut <= 0) return null
                val from = raw.substring(0, cut).trim()
                if (from.isEmpty()) return null
                // 读法允许为空串：那表示「这个词不要念出来」
                val to = raw.substring(cut + 1).trim()
                return Rule(from, to)
            }

            fun encode(from: String, to: String): String = "$from$SEPARATOR$to"
        }
    }
}
