package io.legado.app.help.readaloud.playback

/**
 * 系统 TTS 引擎的语速上限。
 *
 * Android 的 `TextToSpeech.setSpeechRate` 只约定「大于 0」，实际可用区间由各家引擎自己决定，
 * 常见实现把倍率静默夹到 4 倍左右：设 5 或 8.5，听到的仍约是 4 倍，且没有任何回执说明被夹过。
 *
 * 这里不去探测引擎真实上限（没有可靠查询接口，试探式下发会产生一段实际不用的音频），
 * 而是按行业常见值取一个保守上限：超出的部分先夹住再下发，并由调用方提示一次。
 * 夹住不会改变听感（引擎本来就会夹），但能让界面上的值与实际生效值一致。
 */
object SystemTtsRateCeiling {

    /** 保守上限：多数系统引擎实际生效的上界。 */
    const val MAX_RATE = 4.0f

    fun clamp(rate: Float): Float = if (rate > MAX_RATE) MAX_RATE else rate

    fun isClamped(rate: Float): Boolean = rate > MAX_RATE
}
