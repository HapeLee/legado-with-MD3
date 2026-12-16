package io.legado.app.domain.model.readaloud

/**
 * 全局播放倍率在「合成端」与「播放端」之间的拆分（播放-5）。
 *
 * 现状是全局倍率完全由播放端变速，合成请求只带音色自己的 speed。播放端变速靠重采样，
 * 超过 2× 之后齿音和换气声会明显失真；云端合成端的变速质量通常更好，但它有代价：
 * 换倍率等于换一份音频，缓存全部失效，且音色自然度会变。
 *
 * 所以这里不替用户做决定，只提供可逆的换算：
 * - 开启且引擎声明支持 speed：合成端承担到 [SYNTHESIS_MAX]，其余留给播放端；
 * - 关闭或引擎不支持：合成端 1×，全局倍率全给播放端（与旧行为完全一致）。
 */
object ReadAloudSpeedSplit {

    /**
     * 合成端承担的倍率上限。
     *
     * 取 2× 而不是更高：主流云引擎的语速参数普遍以 2× 为常见上界，
     * 再往上各家开始出现截断或直接拒绝，而 2× 以上的失真在播放端也还能接受。
     */
    const val SYNTHESIS_MAX = 2.0f

    /** 合成端倍数；[enabled] 为 false 或引擎不支持语速参数时恒为 1×。 */
    fun synthesisPart(
        globalRate: Float,
        enabled: Boolean,
        supportsSynthesisSpeed: Boolean,
        voiceSpeed: Float = 1f,
        speedRange: ClosedFloatingPointRange<Float> = 0.1f..8f,
    ): Float {
        val requested = when {
            !enabled || !supportsSynthesisSpeed -> 1f
            globalRate <= 1f -> globalRate.coerceAtLeast(0.1f)
            else -> globalRate.coerceAtMost(SYNTHESIS_MAX)
        }
        if (!enabled || !supportsSynthesisSpeed) return 1f
        // 合成请求下发的是 voiceSpeed * requested，provider 只接受 speedRange 内的值。
        // 夹取之后真正生效的倍率是 applied / voiceSpeed；播放端必须除以这个值，
        // 合成端 × 播放端才能严格还原 voiceSpeed * globalRate。
        // 非法音色语速按 1× 处理，与 CloudTtsAudioSynthesizer 的请求侧口径一致。
        val safeVoiceSpeed = voiceSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val applied = (safeVoiceSpeed * requested).coerceIn(speedRange)
        return applied / safeVoiceSpeed
    }

    /**
     * 播放端剩余倍数。
     *
     * 与 [synthesisPart] 相乘必须还原 [globalRate]，否则两处叠加后会得到第三种语速——
     * 这是「合成端也开始变速」这类改动最容易踩的坑。
     */
    fun playerPart(globalRate: Float, synthesisPart: Float): Float =
        if (synthesisPart <= 0f) globalRate else globalRate / synthesisPart

    /**
     * 合成倍率在缓存键里的那一截（缓存-1）。
     *
     * 只有合成端真的变了速，产出的音频字节才不同，键才需要跟着变。合成端不承担倍速时
     * 返回空串——这样用户改一次语速不会把整章缓存全废掉；需要重新合成时也能自洽。
     */
    fun cacheKeySuffix(synthesisPart: Float): String {
        val rounded = Math.round(synthesisPart * 1000f)
        if (rounded == 1000) return ""
        val text = String.format(java.util.Locale.US, "%.3f", synthesisPart)
        return ":x$text"
    }
}
