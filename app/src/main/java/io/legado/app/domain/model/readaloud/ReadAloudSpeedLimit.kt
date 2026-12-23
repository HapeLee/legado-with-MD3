package io.legado.app.domain.model.readaloud

import kotlin.math.roundToInt

/**
 * 朗读语速滑杆与最终倍率之间的换算。
 *
 * 这里只做纯数值换算，不依赖具体播放实现：当前链路允许的上限由平台侧各自传入
 * （系统 TTS 直读 8.5×、ExoPlayer 默认音频链路 8.0×，见
 * `io.legado.app.help.readaloud.playback.PlaybackSpeedLimits`），
 * 这样 Compose 界面不必引用 Media3 的播放实现类。
 */
object ReadAloudSpeedLimit {
    /**
     * 系统 TTS 直读的滑杆上限。
     *
     * 与 `SystemTtsRateCeiling.MAX_RATE`（4.0×，TextToSpeech.setSpeechRate 的可用上限）
     * 保持同一数值：滑杆放得比引擎上限高，界面显示的倍率、进度估算和实际出声就会对不上。
     */
    const val SYSTEM_TTS_MAX = 4.0f

    /** 非 0 用户上限的最小值：滑杆档位从 0.5× 起步，低于它的上限无法表示。 */
    const val MIN_PLAYBACK_CAP = 0.5f

    fun normalizeCap(userCap: Float): Float =
        if (!userCap.isFinite() || userCap <= 0f) 0f else userCap.coerceAtLeast(MIN_PLAYBACK_CAP)

    /**
     * 把倍率上限换算成 `ttsSpeechRate` 的滑杆档位。
     *
     * 滑杆档位与倍率的换算是 `(v + 5) / 10`，所以 8.0× 对应 75、8.5× 对应 80，
     * 4.0× 对应 35。
     */
    fun sliderMax(maxSpeed: Float): Int =
        ((maxSpeed * 10f) - 5f).roundToInt().coerceIn(0, 80)

    /**
     * 叠加用户设置的倍速上限。
     *
     * [userCap] 为 0 表示不额外限制，直接用链路本身的上限。上限只会收窄不会放大：
     * 设成 9× 不会让 8.0× 的 ExoPlayer 链路跑到 9×，否则界面显示与实速又对不上。
     */
    fun cap(linkMax: Float, userCap: Float): Float =
        if (userCap <= 0f) linkMax else minOf(linkMax, normalizeCap(userCap))

    /**
     * 把服务端实际使用的倍率夹进用户上限（[userCap] <= 0 表示不限制）。
     *
     * 上限不能只约束界面滑杆：滑杆上限调低时已保存的 `ttsSpeechRate` 不会变，
     * 播放服务若直接读原值，显示 2× 却仍按 8× 播。
     */
    fun clampRate(rate: Float, userCap: Float): Float =
        if (userCap <= 0f) rate else minOf(rate, normalizeCap(userCap))
}
