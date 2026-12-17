package io.legado.app.help.readaloud.playback

/**
 * 系统 TTS 引擎的音高区间。
 *
 * `TextToSpeech.setPitch` 的官方约定区间是 0.5–2.0，越界值各家引擎的处理不一致：
 * 多数静默夹到边界并照常返回 `SUCCESS`，个别直接拒绝。与语速不同，音高没有
 * 「听感上限」的说法——夹断纯粹是协议边界，所以这里取文档区间本身，不做保守收缩。
 *
 * 为什么要单独夹：变声器的音高档与角色表演的音高是用户可调的连续值，
 * 叠乘之后很容易越过 2.0；不夹的话界面显示 5.0、实际出声 2.0，
 * 用户会以为是音色坏了而不是被夹了。
 */
object SystemTtsPitchRange {

    const val MIN_PITCH = 0.5f
    const val MAX_PITCH = 2.0f

    fun clamp(pitch: Float): Float = pitch.coerceIn(MIN_PITCH, MAX_PITCH)

    fun isClamped(pitch: Float): Boolean = pitch < MIN_PITCH || pitch > MAX_PITCH
}
