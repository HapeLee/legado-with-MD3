package io.legado.app.ui.book.read

import androidx.compose.runtime.Stable

@Stable
internal data class ReadMenuSourceContent(
    val summaryVisible: Boolean,
    val restoreVisible: Boolean,
    val loginVisible: Boolean,
    val payVisible: Boolean,
) {
    val hasContent: Boolean get() = restoreVisible || loginVisible || payVisible
}

internal fun readMenuSourceContent(
    hasChapterSource: Boolean,
    loginVisible: Boolean,
    payVisible: Boolean,
): ReadMenuSourceContent = ReadMenuSourceContent(
    summaryVisible = hasChapterSource,
    restoreVisible = hasChapterSource,
    loginVisible = loginVisible,
    payVisible = payVisible,
)

@Stable
internal data class ReadMenuSourceLayout(
    val width: Float,
    val sourceNameWidth: Float,
    val prefixVisible: Boolean,
)

/** Inputs are measured pixels, so font scale and translated names participate in the decision. */
internal fun readMenuSourceLayout(
    rowWidth: Float,
    sourceNameWidth: Float,
    decorationWidth: Float,
    prefixWidth: Float,
): ReadMenuSourceLayout {
    val limit = rowWidth * 0.46f
    // Keep the compact treatment even for two very short names until both have breathing room.
    val prefixVisible = limit >= 3 * decorationWidth &&
        sourceNameWidth + decorationWidth + prefixWidth <= limit
    val width = (sourceNameWidth + decorationWidth + if (prefixVisible) prefixWidth else 0f)
        .coerceAtMost(limit)
    return ReadMenuSourceLayout(
        width = width,
        sourceNameWidth = (width - decorationWidth - if (prefixVisible) prefixWidth else 0f)
            .coerceAtLeast(0f),
        prefixVisible = prefixVisible,
    )
}
