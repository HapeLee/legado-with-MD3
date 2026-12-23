package io.legado.app.domain.model.readaloud

/**
 * 朗读时长估算：只按字符类别估权重，不依赖任何播放实现。
 *
 * 两处用法共用同一套口径，避免「音效触发点」与「句中续听裁剪」各算一套：
 * - 音效在单元内的延迟起播位置（千分位）；
 * - 取不到音频时长时，估算整段时长用于句中裁剪。
 *
 * 权重按「一个字符大概占多少发音时长」取：汉字 1.0；阿拉伯数字 0.9（一串数字念得慢）；
 * 拉丁字母 0.5（按单词内的字母计）；标点与空白带来停顿但比字短。绝对值不重要，
 * 重要的是中英混排与长数字串下的比例关系——按字符个数平均会把这些段落的时间轴算偏。
 */
object SpeechTimingEstimator {

    const val VERSION = "speech-timing-v1"

    /** 1× 语速下每个权重单位的时长，按中文单字约 220ms 取。 */
    const val BASE_MS_PER_WEIGHT = 220.0

    /** 估算下限：再短的文本也要给播放器留出可裁剪的余量。 */
    const val MIN_ESTIMATED_MS = 300L

    fun weightOf(character: Char): Double = when {
        character.isWhitespace() -> 0.15
        character.isCjk() -> 1.0
        character.isDigit() -> 0.9
        character.isLetter() -> 0.5
        else -> 0.35
    }

    /**
     * [offset] 处的发音进度，换算成 0..1000 的千分位。
     *
     * 空文本返回 1000（已念完），保证调用方不会因为除零拿到 0 而把音效提前到开头。
     */
    fun permilleAt(text: String, offset: Int): Int {
        if (text.isEmpty()) return 1000
        val clamped = offset.coerceIn(0, text.length)
        var before = 0.0
        var total = 0.0
        text.forEachIndexed { index, character ->
            val weight = weightOf(character)
            total += weight
            if (index < clamped) before += weight
        }
        if (total <= 0.0) return 1000
        return ((before / total) * 1000).toInt().coerceIn(0, 1000)
    }

    /** 估算播放时长；[speed] 是实际播放倍率，倍率越高时长越短。 */
    fun estimateMs(text: String, speed: Float): Long {
        if (text.isEmpty()) return MIN_ESTIMATED_MS
        val total = text.sumOf { weightOf(it) }
        val safeSpeed = if (speed <= 0f) 1f else speed
        return (total * BASE_MS_PER_WEIGHT / safeSpeed)
            .toLong()
            .coerceAtLeast(MIN_ESTIMATED_MS)
    }

    private fun Char.isCjk(): Boolean {
        val code = code
        return code in 0x4E00..0x9FFF ||
                code in 0x3400..0x4DBF ||
                code in 0xF900..0xFAFF ||
                code in 0x3040..0x30FF ||
                code in 0xAC00..0xD7AF
    }
}
