package io.legado.app.ui.book.info

internal data class BookInfoBackdropStyle(
    val showCover: Boolean,
    val blurCover: Boolean,
    val applySeedOverlay: Boolean,
    val washoutCover: Boolean = false,
)

internal fun resolveBookInfoBackdropStyle(
    backgroundMode: String,
    isEInkMode: Boolean = false,
): BookInfoBackdropStyle {
    // 取值与主题设置持久化的 bookInfoBackground 一致：off/ off_for_default / on
    val base = when (backgroundMode) {
        "off" -> BookInfoBackdropStyle(
            showCover = true,
            blurCover = false,
            applySeedOverlay = true,
        )

        "off_for_default" -> BookInfoBackdropStyle(
            showCover = false,
            blurCover = false,
            applySeedOverlay = false,
        )

        else -> BookInfoBackdropStyle(
            showCover = true,
            blurCover = true,
            applySeedOverlay = true,
        )
    }
    if (!isEInkMode) return base
    return if (base.showCover) {
        base.copy(
            blurCover = false,
            applySeedOverlay = false,
            washoutCover = true,
        )
    } else {
        base.copy(
            blurCover = false,
            applySeedOverlay = false,
            washoutCover = false,
        )
    }
}
