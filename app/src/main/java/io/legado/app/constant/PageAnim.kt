package io.legado.app.constant

import androidx.annotation.IntDef

@Suppress("ConstPropertyName")
object PageAnim {

    const val coverPageAnim = 0

    const val slidePageAnim = 1

    const val simulationPageAnim = 2

    const val scrollPageAnim = 3

    const val fadePageAnim = 4
    const val noAnim = 5
    const val iosCurlPageAnim = 6
    const val googleCurlPageAnim = 7
    const val parallaxPageAnim = 8

    @Target(AnnotationTarget.VALUE_PARAMETER)
    @Retention(AnnotationRetention.SOURCE)
    @IntDef(
        coverPageAnim,
        slidePageAnim,
        simulationPageAnim,
        scrollPageAnim,
        fadePageAnim,
        noAnim,
        iosCurlPageAnim,
        googleCurlPageAnim,
        parallaxPageAnim,
    )
    annotation class Anim

    fun resolveEffectivePageAnim(configuredPageAnim: Int, eInkGlobalMode: Boolean): Int {
        return if (eInkGlobalMode && configuredPageAnim != scrollPageAnim) {
            noAnim
        } else {
            configuredPageAnim
        }
    }

}
