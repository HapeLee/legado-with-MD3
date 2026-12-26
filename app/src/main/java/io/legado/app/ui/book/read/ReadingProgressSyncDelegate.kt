package io.legado.app.ui.book.read

import android.content.Context
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.usecase.GetReadingProgressUseCase
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.help.messageRes
import io.legado.app.model.ReadBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 云端阅读进度同步域：
 * 1. 让 [ReadBookUiState.isReadingProgressSyncConfigured] 反映**当前**的云端可用性，而不是开书瞬间的快照；
 * 2. 承接菜单「获取云端进度 / 覆盖云端进度」的初始化补齐、拉取、异常分类提示与本地/云端冲突决策。
 *
 * 与 [ReadReplaceRuleDelegate] 同形，自己开订阅，通过 [start] 启动。
 */
class ReadingProgressSyncDelegate(
    private val scope: CoroutineScope,
    private val getReadingProgressUseCase: GetReadingProgressUseCase,
    private val host: Host,
    private val messages: Messages,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onLogError: (String, Throwable) -> Unit = { msg, error -> AppLog.put(msg, error) },
    private val currentBookIdentity: (() -> Pair<String, String>?)? = null,
    private val currentPosition: (() -> Pair<Int, Int>?)? = null,
) {

    constructor(
        context: Context,
        scope: CoroutineScope,
        getReadingProgressUseCase: GetReadingProgressUseCase,
        onSyncConfigured: (Boolean) -> Unit,
        onConfirmSync: (BookProgress) -> Unit,
        onApplyProgress: (BookProgress) -> Unit,
        onToast: (String) -> Unit,
    ) : this(
        scope = scope,
        getReadingProgressUseCase = getReadingProgressUseCase,
        host = object : Host {
            override fun setSyncConfigured(configured: Boolean) = onSyncConfigured(configured)
            override fun showConfirmSyncDialog(progress: BookProgress) = onConfirmSync(progress)
            override fun applyProgress(progress: BookProgress) = onApplyProgress(progress)
            override fun showToast(message: String) = onToast(message)
        },
        messages = defaultMessages(context),
        currentBookIdentity = { ReadBook.book?.let { it.name to it.author } },
        currentPosition = { ReadBook.durChapterIndex to ReadBook.durChapterPos },
    )

    /** 宿主投影接口：由 [ReadBookViewModel] 承接状态更新、弹窗与跳转。 */
    interface Host {
        fun setSyncConfigured(configured: Boolean)
        fun showConfirmSyncDialog(progress: BookProgress)
        fun applyProgress(progress: BookProgress)
        fun showToast(message: String)
    }

    /** 拉取结果的本地化文案提供器，便于纯 JVM 单测注入而不依赖 Android Context。 */
    interface Messages {
        fun empty(): String
        fun success(): String
        fun failed(error: Throwable): String
    }

    private var pullJob: Job? = null

    /** 订阅云端可用性变更（StateFlow 会立刻回放当前值，晚订阅也不会漏掉初始态）。 */
    fun start() {
        scope.launch {
            getReadingProgressUseCase.isConfiguredFlow.collect(host::setSyncConfigured)
        }
    }

    /** 打开阅读菜单时补齐云端配置（上游 `onPrepareOptionsMenu` 的重算时机）。初始化走网络，故在 IO。 */
    fun ensureConfigured() {
        scope.launch(ioDispatcher) {
            getReadingProgressUseCase.ensureConfigured()
        }
    }

    /**
     * 菜单点击路径用：必须**等**初始化结束再落真正的读写，否则首次点击会撞上
     * `authorization` 仍为空而被静默丢弃（上传只返回 false，界面上没有任何反馈）。
     */
    suspend fun ensureConfiguredNow() {
        withContext(ioDispatcher) {
            getReadingProgressUseCase.ensureConfigured()
        }
    }

    /**
     * 手动拉取云端进度并决策：
     * - 失败（未配置 / 断网 / 401/403 认证失败 / 5xx 服务端错误 / 损坏 JSON）→ 本地化提示失败原因；
     * - 云端尚无该书进度（HTTP 404 → null）→ 提示「未获取到云端阅读进度」；
     * - 本地进度比云端更靠后 → 弹覆盖确认弹窗；
     * - 云端进度与本地持平或更靠后 → 直接应用并提示「进度同步成功」。
     */
    fun pullCloudProgress(book: Book) {
        val livePos = currentPosition?.invoke()
        pullCloudProgress(
            bookName = book.name,
            bookAuthor = book.author,
            localChapterIndex = livePos?.first ?: book.durChapterIndex,
            localChapterPos = livePos?.second ?: book.durChapterPos,
        )
    }

    internal fun pullCloudProgress(
        bookName: String,
        bookAuthor: String,
        localChapterIndex: Int,
        localChapterPos: Int,
    ) {
        pullJob?.cancel()
        pullJob = scope.launch {
            val result = try {
                withContext(ioDispatcher) {
                    getReadingProgressUseCase.pull(bookName, bookAuthor)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            // 网络往返期间若已切换到另一本书（或当前已无活跃书籍），直接丢弃旧书进度结果，防止跨书覆盖跳转。
            val identityProvider = currentBookIdentity
            if (identityProvider != null && identityProvider() != (bookName to bookAuthor)) {
                return@launch
            }
            result.onFailure { error ->
                onLogError("获取云端阅读进度失败\n${error.localizedMessage}", error)
                host.showToast(messages.failed(error))
                return@launch
            }
            val remote = result.getOrNull()
            if (remote == null) {
                host.showToast(messages.empty())
                return@launch
            }
            val latestPos = currentPosition?.invoke()
            val effectiveChapterIndex = latestPos?.first ?: localChapterIndex
            val effectiveChapterPos = latestPos?.second ?: localChapterPos
            val remoteProgress = remote.toBookProgress()
            val localExceedsCloud = remoteProgress.durChapterIndex < effectiveChapterIndex ||
                (remoteProgress.durChapterIndex == effectiveChapterIndex &&
                    remoteProgress.durChapterPos < effectiveChapterPos)
            if (localExceedsCloud) {
                host.showConfirmSyncDialog(remoteProgress)
            } else {
                host.applyProgress(remoteProgress)
                host.showToast(messages.success())
            }
        }
    }

    private fun ReadingProgress.toBookProgress(): BookProgress = BookProgress(
        name = name,
        author = author,
        durChapterIndex = durChapterIndex,
        durChapterPos = durChapterPos,
        durChapterTime = durChapterTime,
        durChapterTitle = durChapterTitle,
    )

    companion object {
        fun defaultMessages(context: Context): Messages = object : Messages {
            override fun empty(): String = context.getString(R.string.sync_book_progress_empty)

            override fun success(): String = context.getString(R.string.sync_book_progress_success)

            override fun failed(error: Throwable): String {
                val reason = context.getString(classifyWebDavFailure(error).kind.messageRes())
                return context.getString(R.string.sync_book_progress_failed, reason)
            }
        }
    }
}
