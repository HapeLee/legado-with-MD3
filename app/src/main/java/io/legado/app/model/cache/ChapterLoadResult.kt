package io.legado.app.model.cache

/** 阅读章正文的等待上限：读者正盯着这一章，超过这个时间就该给出口，而不是继续转圈。 */
const val READ_CHAPTER_TIMEOUT_MS = 30_000L

/**
 * 正文装载结果。
 *
 * 之前三条装载路径各自返回 String，失败时把错误文案混在正文里返回，调用方无法区分
 * 「拿到了正文」和「拿到了一句错误」。这里把三种结局分开，调用方才能给出不同的出口。
 */
sealed interface ChapterLoadResult {

    data class Success(val content: String) : ChapterLoadResult

    /** 等待方自己的 deadline 到了。底层请求仍在跑，可能已经被预取或朗读接手。 */
    data object Timeout : ChapterLoadResult

    data class Error(val cause: Throwable) : ChapterLoadResult
}

/** 朗读侧把装载失败抛给 [io.legado.app.service.BaseReadAloudService] 的 onError，带上可读原因。 */
class ChapterLoadException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
