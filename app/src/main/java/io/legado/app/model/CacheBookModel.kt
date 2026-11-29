package io.legado.app.model

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.ConcurrentException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coroutine.CompositeCoroutine
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.cache.CACHE_DOWNLOAD_RETRY_LIMIT
import io.legado.app.model.cache.CacheChapterProgress
import io.legado.app.model.cache.CacheChapterProgressPhase
import io.legado.app.model.cache.CacheDownloadCandidate
import io.legado.app.model.cache.CacheDownloadQueue
import io.legado.app.model.cache.CacheDownloadRepository
import io.legado.app.model.cache.CacheDownloadRequest
import io.legado.app.model.cache.CacheDownloadSource
import io.legado.app.model.cache.CacheDownloadStateStore
import io.legado.app.model.cache.ChapterLoadCoordinator
import io.legado.app.model.cache.ChapterLoadResult
import io.legado.app.model.cache.ChapterSelection
import io.legado.app.model.cache.cacheRetryBackoffMs
import io.legado.app.model.cache.READ_CHAPTER_TIMEOUT_MS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

class CacheBookModel(
    @Volatile var bookSource: BookSource,
    @Volatile var book: Book,
    private val host: Host,
) {

    private companion object {
        /**
         * 阅读中的正文请求超时。
         *
         * 只在等着看这一章时生效：请求挂住时阅读页没有任何正文可显示，只能停在占位页，
         * 所以必须尽快把失败交给上层（占位页之外还给了「重试/换源」出口）。原先和批量缓存
         * 共用 120s，书源偶发挂起时用户会一直看到「加载中」。
         */
        const val READ_DOWNLOAD_TIMEOUT_MS = READ_CHAPTER_TIMEOUT_MS

        /** 批量缓存的单章超时：后台任务，不挡任何界面，保持原值。 */
        const val CACHE_DOWNLOAD_TIMEOUT_MS = 120_000L

        /** 阅读章正文失败后的自动重试次数（只对当前正在读的这一章生效）。 */
        const val READ_DOWNLOAD_RETRY_LIMIT = 1

        /**
         * 正文装载用的进程级作用域。
         *
         * 不能挂在调用方 scope 上：读者 30s 超时返回后，底层请求还要继续为预取/朗读跑完。
         * 也不能跟着本书的缓存任务启停——[stop] 停的是下载队列，不该把读者正在等的请求一起掐掉。
         */
        val loadScope = CoroutineScope(SupervisorJob() + IO)
    }

    interface Host {
        val stateStore: CacheDownloadStateStore
        val cacheBookMap: ConcurrentHashMap<String, CacheBookModel>
        fun incrementSuccessCount(bookUrl: String, chapterIndex: Int): Int
        fun onTaskQueuesChanged(bookUrl: String)
        fun onTaskRemoved(bookUrl: String, clearState: Boolean = false)
        fun onExplicitBookQueued(bookUrl: String)
        fun emitDownloadingIndices(bookUrl: String, indices: Set<Int>)
        fun emitDownloadError(bookUrl: String, indices: Set<Int>)
        fun emitChapterCached(chapter: BookChapter)
        fun errorIndices(bookUrl: String): Set<Int>
    }

    data class Diagnostics(
        val waitingChapterCount: Int,
        val runningChapterCount: Int,
        val trackedChapterTaskCount: Int,
        val isLoading: Boolean,
        val waitingRetry: Boolean,
    )

    private val queue = CacheDownloadQueue()
    private val onDownloadSet = linkedSetOf<Int>()
    private val canceledDownloadSet = hashSetOf<Int>()
    private val pausedChapterSet = linkedSetOf<Int>()
    private val pendingReadRequestMap = hashMapOf<Int, PendingReadRequest>()
    /** 同章在途正文请求：阅读、预取、朗读共享同一份网络请求，各自只带自己的 deadline。 */
    private val contentLoader = ChapterLoadCoordinator(loadScope)
    private val chapterTasks = hashMapOf<Int, Coroutine<*>>()
    private val tasks = CompositeCoroutine()
    private val repository = CacheDownloadRepository()
    private val retryCountMap = hashMapOf<Int, Int>()
    @Volatile
    private var isStopped = false
    @Volatile
    private var waitingRetry = false
    @Volatile
    private var isLoading = false
    @Volatile
    private var isPaused = false

    @Synchronized
    private fun notifyDownloadSetChanged() {
        host.emitDownloadingIndices(book.bookUrl, onDownloadSet.toSet())
        if (host.cacheBookMap[book.bookUrl] === this) {
            host.stateStore.updateBookQueue(
                bookUrl = book.bookUrl,
                waitingCount = queue.waitingCount(),
                runningIndices = onDownloadSet.toSet(),
                pausedIndices = pausedChapterSet.toSet(),
            )
        }
    }

    @Synchronized
    private fun notifyErrorChanged() {
        val errors = host.errorIndices(book.bookUrl)
        host.emitDownloadError(book.bookUrl, errors)
    }

    @Synchronized
    fun queueCounts(): Pair<Int, Int> = queue.waitingCount() to onDownloadSet.size

    @Synchronized
    fun isWaiting(index: Int): Boolean = queue.isWaiting(index)

    @Synchronized
    fun isDownloading(index: Int): Boolean = onDownloadSet.contains(index)

    fun isPaused(): Boolean = isPaused

    @Synchronized
    fun isPaused(index: Int): Boolean {
        return pausedChapterSet.contains(index) ||
                (isPaused && (queue.isWaiting(index) || onDownloadSet.contains(index)))
    }

    @Synchronized
    fun downloadingIndices(): Set<Int> = onDownloadSet.toSet()

    @Synchronized
    fun pausedIndices(): Set<Int> = pausedChapterSet.toSet()

    @Synchronized
    fun pausedCount(): Int {
        return pausedChapterSet.size + if (isPaused) {
            queue.waitingCount() + onDownloadSet.size
        } else {
            0
        }
    }

    @Synchronized
    fun isRun(): Boolean {
        return queue.waitingCount() > 0 || onDownloadSet.isNotEmpty() || isLoading || chapterTasks.isNotEmpty()
    }

    fun isStop(): Boolean {
        return isStopped || (!isRun() && !waitingRetry)
    }

    fun isLoading(): Boolean = isLoading

    fun isWaitingRetry(): Boolean = waitingRetry

    @Synchronized
    fun hasQueuedDownloads(): Boolean {
        return queue.waitingCount() > 0 ||
                onDownloadSet.isNotEmpty() ||
                pausedChapterSet.isNotEmpty() ||
                isLoading ||
                chapterTasks.isNotEmpty()
    }

    @Synchronized
    fun hasRunnableDownloads(): Boolean {
        return !isPaused && (
                queue.waitingCount() > 0 ||
                        onDownloadSet.isNotEmpty() ||
                        isLoading ||
                        chapterTasks.isNotEmpty()
                )
    }

    /**
     * 是否占用下载槽：正文/图片进行中、加载目录、或失败重试退避中。
     * 不含仅 waiting——独占 FIFO 下后续书会带着 waiting 干等，不能据此判定「正在下载」。
     * 用于恢复时是否 [moveToTail]：有其它书占槽则队尾，否则队首。
     */
    @Synchronized
    fun hasInFlightDownloads(): Boolean {
        return waitingRetry || (
                !isPaused && (
                        onDownloadSet.isNotEmpty() ||
                                chapterTasks.isNotEmpty() ||
                                isLoading
                        )
                )
    }

    /**
     * 有可启动的下载任务（队列中有待下载章节或正在加载目录）。
     * 与 [hasRunnableDownloads] 不同，不包含已在执行中的任务。
     * 用于判断是否需要向下载循环 emit 模型，避免无新章节可取时的高频空转。
     *
     * 注意：多书 FIFO 选「独占队首」必须用 [hasRunnableDownloads]（或重试中），
     * 不能用本方法——否则并发下图时 waiting 暂时为空会跳过当前书去调度下一本。
     */
    @Synchronized
    fun hasLaunchableChapters(): Boolean {
        return !isPaused && (queue.hasLaunchableChapter(onDownloadSet) || isLoading)
    }

    @Synchronized
    fun diagnostics(): Diagnostics {
        return Diagnostics(
            waitingChapterCount = queue.waitingCount(),
            runningChapterCount = onDownloadSet.size,
            trackedChapterTaskCount = chapterTasks.size,
            isLoading = isLoading,
            waitingRetry = waitingRetry,
        )
    }

    @Synchronized
    fun setLoading() {
        isLoading = true
        host.onTaskQueuesChanged(book.bookUrl)
    }

    @Synchronized
    fun pause(): Boolean {
        if (!hasQueuedDownloads()) return false
        isPaused = true
        isLoading = false
        waitingRetry = false
        // 整书暂停：进行中与等待中的章节都移出调度队列，转入单章暂停集合。
        // onCancel 使用 requeue=false，避免与超时/失败路径双重入队。
        onDownloadSet.toList().forEach { index ->
            canceledDownloadSet.add(index)
            pausedChapterSet.add(index)
            host.stateStore.clearChapterProgress(book.bookUrl, index)
        }
        onDownloadSet.clear()
        for (index in queue.waitingIndices()) {
            queue.removeChapter(index)
            pausedChapterSet.add(index)
        }
        chapterTasks.values.toList().forEach { task ->
            tasks.delete(task)
            task.cancel()
        }
        chapterTasks.clear()
        notifyDownloadSetChanged()
        host.onTaskQueuesChanged(book.bookUrl)
        return true
    }

    @Synchronized
    fun resume(): Boolean {
        if (!isPaused && pausedChapterSet.isEmpty()) return false
        isPaused = false
        if (pausedChapterSet.isNotEmpty()) {
            queue.enqueue(ChapterSelection.Indices(pausedChapterSet.toSet()))
            pausedChapterSet.clear()
        }
        notifyDownloadSetChanged()
        host.onTaskQueuesChanged(book.bookUrl)
        return true
    }

    @Synchronized
    fun stop() {
        queue.clear()
        canceledDownloadSet.clear()
        pausedChapterSet.clear()
        chapterTasks.clear()
        pendingReadRequestMap.clear()
        tasks.clear()
        retryCountMap.clear()
        isStopped = true
        isPaused = false
        isLoading = false
        onDownloadSet.clear()
        notifyDownloadSetChanged()
        host.onTaskQueuesChanged(book.bookUrl)
    }

    fun addDownload(start: Int, end: Int) {
        addRequest(
            CacheDownloadRequest(
                book.bookUrl,
                ChapterSelection.Range(start, end),
                CacheDownloadSource.ReadPreload,
            )
        )
    }

    fun addDownloads(indices: Iterable<Int>) {
        val values = indices.toSet()
        if (values.isEmpty()) return
        addRequest(
            CacheDownloadRequest(
                book.bookUrl,
                ChapterSelection.Indices(values),
                CacheDownloadSource.Manual,
            )
        )
    }

    fun addRequest(request: CacheDownloadRequest) {
        val enqueueExplicit = request.source != CacheDownloadSource.ReadPreload
        // 先入 FIFO，再暴露可调度章节。若反过来，冷启动多书并行准入时会出现：
        // 已在 taskMap 且 waiting>0、尚未 ensure → processJob 当成非 FIFO 预下载并行。
        // 锁序：仅 fifo → 释放 → model，与 startProcessJob（fifo snapshot 后调 model）不 ABBA。
        if (enqueueExplicit) {
            host.onExplicitBookQueued(book.bookUrl)
        }
        synchronized(this) {
            isStopped = false
            val selected = selectionIndices(request.selection)
            // An explicit request resumes only its selected chapters. Reader preloads must not
            // override a user's pause for this book or the global download queue.
            if (isPaused && request.source != CacheDownloadSource.ReadPreload) {
                releaseBookPauseKeepingOnly(selected)
                isPaused = false
            }
            when (val selection = request.selection) {
                is ChapterSelection.Range -> {
                    canceledDownloadSet.removeAll { it in selection.start..selection.end }
                    pausedChapterSet.removeAll { it in selection.start..selection.end }
                }
                is ChapterSelection.Indices -> selection.values.forEach {
                    canceledDownloadSet.remove(it)
                    pausedChapterSet.remove(it)
                }
                is ChapterSelection.Single -> {
                    canceledDownloadSet.remove(selection.index)
                    pausedChapterSet.remove(selection.index)
                }
            }
            queue.enqueue(request)
            // 单章/少量章节提到队首，避免排在失败重试之后；大 Range 保持懒游标
            when (val selection = request.selection) {
                is ChapterSelection.Single -> queue.prioritize(selection.index)
                is ChapterSelection.Indices -> {
                    if (selection.values.size <= 16) {
                        selection.values.toList().asReversed().forEach { queue.prioritize(it) }
                    }
                }
                is ChapterSelection.Range -> Unit
            }
            host.cacheBookMap[book.bookUrl] = this
            isLoading = false
            notifyDownloadSetChanged()
            host.onTaskQueuesChanged(book.bookUrl)
        }
    }

    fun addDownload(index: Int) {
        addDownload(index, index)
    }

    private fun onSuccess(chapter: BookChapter) {
        synchronized(this) {
            onDownloadSet.remove(chapter.index)
            chapterTasks.remove(chapter.index)
            host.incrementSuccessCount(book.bookUrl, chapter.index)
            retryCountMap.remove(chapter.index)
            host.stateStore.markSuccess(book.bookUrl, chapter.index)
        }
        notifyDownloadSetChanged()
        notifyErrorChanged()
        host.emitChapterCached(chapter)
    }

    private fun onPreError(chapter: BookChapter, error: Throwable) {
        synchronized(this) {
            waitingRetry = true
            if (error !is ConcurrentException) {
                retryCountMap[chapter.index] = (retryCountMap[chapter.index] ?: 0) + 1
                host.stateStore.markFailed(book.bookUrl, chapter.index)
            }
            onDownloadSet.remove(chapter.index)
            chapterTasks.remove(chapter.index)
        }
    }

    /** 返回 true 表示已重新入队（还会有下一次尝试），失败不该就此通知等待方。 */
    private fun onPostError(chapter: BookChapter, error: Throwable): Boolean {
        synchronized(this) {
            val retryCount = retryCountMap[chapter.index] ?: 0
            val willRetry = retryCount < CACHE_DOWNLOAD_RETRY_LIMIT && !isStopped
            if (willRetry) {
                queue.enqueue(ChapterSelection.Single(chapter.index))
            } else {
                AppLog.put("下载${book.name}-${chapter.title}失败\n${error.localizedMessage}", error)
            }
            waitingRetry = false
            return willRetry
        }
    }

    /** 本次失败后还会重试则返回重试序号（1 起），否则返回 0（不必再等退避）。 */
    @Synchronized
    private fun retryAttemptAfterFailure(index: Int): Int {
        val attempt = retryCountMap[index] ?: 0
        return if (attempt in 1 until CACHE_DOWNLOAD_RETRY_LIMIT && !isStopped) attempt else 0
    }

    private fun onError(chapter: BookChapter, error: Throwable) {
        onPreError(chapter, error)
        onPostError(chapter, error)
        notifyDownloadSetChanged()
        notifyErrorChanged()
    }

    private fun onCancel(index: Int, requeue: Boolean = true) {
        synchronized(this) {
            onDownloadSet.remove(index)
            chapterTasks.remove(index)
            val wasCanceled = canceledDownloadSet.remove(index)
            if (requeue && !isStopped && !wasCanceled) {
                queue.enqueue(ChapterSelection.Single(index))
            }
        }
        notifyDownloadSetChanged()
    }

    private fun onFinally() {
        val shouldRemove: Boolean
        val bookUrl = book.bookUrl
        synchronized(this) {
            shouldRemove = queue.waitingCount() == 0 && onDownloadSet.isEmpty() && pausedChapterSet.isEmpty()
        }
        if (shouldRemove) {
            host.onTaskRemoved(bookUrl)
        } else {
            host.onTaskQueuesChanged(bookUrl)
        }
        notifyDownloadSetChanged()
    }

    @Synchronized
    fun removeDownload(index: Int): Boolean {
        val removedWaiting = queue.removeChapter(index)
        val removedPaused = pausedChapterSet.remove(index)
        val task = chapterTasks.remove(index)
        val removedRunning = onDownloadSet.contains(index) || task != null
        if (removedRunning) {
            canceledDownloadSet.add(index)
            onDownloadSet.remove(index)
            task?.let {
                tasks.delete(it)
                it.cancel()
            }
        }
        if (!removedWaiting && !removedRunning && !removedPaused) return false
        notifyDownloadSetChanged()
        if (queue.waitingCount() == 0 && onDownloadSet.isEmpty() && pausedChapterSet.isEmpty()) {
            host.onTaskRemoved(book.bookUrl, clearState = true)
        } else {
            host.onTaskQueuesChanged(book.bookUrl)
        }
        return true
    }

    @Synchronized
    fun pauseDownload(index: Int): Boolean {
        val removedWaiting = queue.removeChapter(index)
        val task = chapterTasks.remove(index)
        val removedRunning = onDownloadSet.contains(index) || task != null
        if (!removedWaiting && !removedRunning) return false
        pausedChapterSet.add(index)
        if (removedRunning) {
            canceledDownloadSet.add(index)
            onDownloadSet.remove(index)
            task?.let {
                tasks.delete(it)
                it.cancel()
            }
        }
        host.stateStore.clearChapterProgress(book.bookUrl, index)
        notifyDownloadSetChanged()
        host.onTaskQueuesChanged(book.bookUrl)
        return true
    }

    @Synchronized
    fun resumeDownload(index: Int): Boolean {
        val fromChapterPause = pausedChapterSet.remove(index)
        val bookPaused = isPaused
        // 整书暂停时 isPaused(index) 对等待中章节为 true，但章节不在 pausedChapterSet
        if (!fromChapterPause && !bookPaused) return false
        if (bookPaused) {
            releaseBookPauseKeepingOnly(setOf(index))
        }
        if (!queue.isWaiting(index)) {
            queue.enqueue(ChapterSelection.Single(index))
        }
        queue.prioritize(index)
        notifyDownloadSetChanged()
        host.onTaskQueuesChanged(book.bookUrl)
        return true
    }

    /**
     * 解除整书暂停：仅 [keepRunnable] 留在等待队列，其余等待章转入单章暂停。
     */
    private fun releaseBookPauseKeepingOnly(keepRunnable: Set<Int>) {
        if (!isPaused) return
        for (idx in queue.waitingIndices()) {
            if (idx !in keepRunnable) {
                queue.removeChapter(idx)
                pausedChapterSet.add(idx)
            }
        }
        isPaused = false
    }

    private fun selectionIndices(selection: ChapterSelection): Set<Int> {
        return when (selection) {
            is ChapterSelection.Range -> (selection.start..selection.end).toSet()
            is ChapterSelection.Indices -> selection.values
            is ChapterSelection.Single -> setOf(selection.index)
        }
    }

    /**
     * 从待下载列表内取第一条下载
     */
    fun download(scope: CoroutineScope, context: CoroutineContext) {
        val candidate = nextDownloadCandidate() ?: return
        val chapterIndex = candidate.chapterIndex
        val chapter = repository.getChapter(book.bookUrl, chapterIndex) ?: run {
            onSkipped(chapterIndex)
            return
        }
        if (chapter.isVolume) {
            host.emitChapterCached(chapter)
            onSkipped(chapterIndex)
            return
        }
        if (repository.hasImageContent(book, chapter, queue.isExplicitDownload(chapter.index))) {
            onSkipped(chapterIndex)
            return
        }

        if (repository.hasContent(book, chapter)) {
            reportImageDownloadProgress(chapter, completed = 0)
            val task = repository.saveCachedImagesTask(
                scope = scope,
                context = context,
                bookSource = bookSource,
                book = book,
                chapter = chapter,
                explicitDownload = queue.isExplicitDownload(chapter.index),
                start = CoroutineStart.LAZY,
                onProgress = { completed, total ->
                    reportImageDownloadProgress(chapter, completed, total)
                },
            )
            if (!attachTaskIfActive(task, chapter, chapterIndex, scope, context)) {
                task.cancel()
                return
            }
            task.start()
            return
        }

        reportContentDownloadProgress(chapterIndex)
        val task = repository.cacheContentTask(
            scope = scope,
            bookSource = bookSource,
            book = book,
            chapter = chapter,
            context = context,
            start = CoroutineStart.LAZY,
            executeContext = context,
        ).timeout(CACHE_DOWNLOAD_TIMEOUT_MS)
        if (!attachTaskIfActive(task, chapter, chapterIndex, scope, context, chainImagesAfterContent = true)) {
            task.cancel()
            return
        }
        task.start()
    }

    @Synchronized
    private fun nextDownloadCandidate(): CacheDownloadCandidate? {
        if (isPaused) return null
        val candidate = queue.next(book.bookUrl, onDownloadSet)
        if (candidate == null) {
            notifyDownloadSetChanged()
            if (!isLoading && onDownloadSet.isEmpty() && pausedChapterSet.isEmpty()) {
                host.onTaskRemoved(book.bookUrl)
            } else {
                host.onTaskQueuesChanged(book.bookUrl)
            }
            return null
        }
        val chapterIndex = candidate.chapterIndex
        if (onDownloadSet.contains(chapterIndex)) {
            return null
        }
        onDownloadSet.add(chapterIndex)
        host.stateStore.clearFailure(book.bookUrl, chapterIndex)
        notifyDownloadSetChanged()
        return candidate
    }

    @Synchronized
    private fun onSkipped(index: Int) {
        onDownloadSet.remove(index)
        chapterTasks.remove(index)
        notifyDownloadSetChanged()
        if (queue.waitingCount() == 0 && onDownloadSet.isEmpty() && pausedChapterSet.isEmpty() && !isLoading) {
            host.onTaskRemoved(book.bookUrl)
        } else {
            host.onTaskQueuesChanged(book.bookUrl)
        }
    }

    @Synchronized
    private fun <T> attachTaskIfActive(
        task: Coroutine<T>,
        chapter: BookChapter,
        chapterIndex: Int,
        scope: CoroutineScope,
        context: CoroutineContext,
        chainImagesAfterContent: Boolean = false,
    ): Boolean {
        if (isStopped || isPaused || !onDownloadSet.contains(chapterIndex)) {
            if (!isStopped && isPaused && onDownloadSet.remove(chapterIndex)) {
                queue.enqueue(ChapterSelection.Single(chapterIndex))
                notifyDownloadSetChanged()
                host.onTaskQueuesChanged(book.bookUrl)
            }
            return false
        }
        attachCallbacks(task, chapter, chapterIndex, scope, context, chainImagesAfterContent)
        chapterTasks[chapterIndex] = task
        tasks.add(task)
        return true
    }

    private fun <T> attachCallbacks(
        task: Coroutine<T>,
        chapter: BookChapter,
        chapterIndex: Int,
        scope: CoroutineScope,
        context: CoroutineContext,
        chainImagesAfterContent: Boolean = false,
        content: String? = null,
    ) {
        task.onSuccess(IO) {
            synchronized(this@CacheBookModel) {
                // 与 addRequest 共用锁：用途复核和完成提交之间不能插入新的显式请求。
                val explicitDownload = queue.isExplicitDownload(chapterIndex)
                if ((chainImagesAfterContent || explicitDownload) &&
                    !repository.hasImageContent(book, chapter, explicitDownload)) {
                    startImageCacheTask(
                        scope, context, chapter, chapterIndex,
                        (it as? String) ?: content ?: BookHelp.getContent(book, chapter).orEmpty(),
                    )
                    return@onSuccess
                }
                completeChapterCache(chapter, content ?: (it as? String))
            }
        }.onError(IO) {
            onPreError(chapter, it)
            // 按失败次数退避；用满次数的最后一次不再空等，避免整书在队首挂住。
            val attempt = retryAttemptAfterFailure(chapter.index)
            var willRetry = false
            try {
                if (attempt > 0) delay(cacheRetryBackoffMs(attempt))
            } finally {
                // finally 保证取消路径也能把 waitingRetry 复位
                willRetry = onPostError(chapter, it)
            }
            // 中间失败会重新入队，不能惊动等待方；只有终败才让失败卡片接管
            if (!willRetry) {
                chapterLoadFailed(chapter, downloadFailureText(it))
            }
        }.onCancel(IO) {
            // 失败重试由 onError 入队；主动暂停由 pause/pauseDownload 入队或标记 canceled
            onCancel(chapterIndex, requeue = false)
            consumePendingReadRequest(chapter.index)
            if (ReadBook.book?.bookUrl == book.bookUrl) {
                ReadBook.removeLoading(chapter.index)
            }
        }.onFinally(IO) {
            if (chapterTasks[chapterIndex] === task) {
                chapterTasks.remove(chapterIndex)
                tasks.delete(task)
            }
            onFinally()
        }
    }

    private fun completeChapterCache(chapter: BookChapter, content: String?) {
        onSuccess(chapter)
        content?.let { emitPendingReadContent(chapter, it) }
    }

    @Synchronized
    private fun startImageCacheTask(
        scope: CoroutineScope,
        context: CoroutineContext,
        chapter: BookChapter,
        chapterIndex: Int,
        content: String,
    ) {
        if (isStopped || isPaused || !onDownloadSet.contains(chapterIndex)) {
            if (!isStopped && isPaused && onDownloadSet.remove(chapterIndex)) {
                queue.enqueue(ChapterSelection.Single(chapterIndex))
            } else {
                onDownloadSet.remove(chapterIndex)
            }
            host.stateStore.clearChapterProgress(book.bookUrl, chapterIndex)
            notifyDownloadSetChanged()
            host.onTaskQueuesChanged(book.bookUrl)
            return
        }
        reportImageDownloadProgress(chapter, completed = 0)
        val imageTask = repository.saveCachedImagesTask(
            scope = scope,
            context = context,
            bookSource = bookSource,
            book = book,
            chapter = chapter,
            explicitDownload = queue.isExplicitDownload(chapter.index),
            start = CoroutineStart.LAZY,
            onProgress = { completed, total ->
                reportImageDownloadProgress(chapter, completed, total)
            },
        )
        attachCallbacks(imageTask, chapter, chapterIndex, scope, context, content = content)
        chapterTasks[chapterIndex] = imageTask
        tasks.add(imageTask)
        imageTask.start()
    }

    private fun reportContentDownloadProgress(chapterIndex: Int) {
        host.stateStore.updateChapterProgress(
            book.bookUrl,
            chapterIndex,
            CacheChapterProgress(
                phase = CacheChapterProgressPhase.CONTENT,
                completed = 0,
                total = 1,
            ),
        )
    }

    private fun reportImageDownloadProgress(
        chapter: BookChapter,
        completed: Int,
        total: Int = imageCountInChapter(chapter),
    ) {
        host.stateStore.updateChapterProgress(
            book.bookUrl,
            chapter.index,
            CacheChapterProgress(
                phase = CacheChapterProgressPhase.IMAGES,
                completed = completed,
                total = total,
            ),
        )
    }

    private fun imageCountInChapter(chapter: BookChapter): Int {
        val content = BookHelp.getContent(book, chapter) ?: return 0
        return BookHelp.countImagesInContent(chapter, content)
    }

    private suspend fun ensureChapterImagesCached(chapter: BookChapter) {
        if (repository.hasImageContent(book, chapter, queue.isExplicitDownload(chapter.index))) return
        reportImageDownloadProgress(chapter, completed = 0)
        repository.saveCachedImagesAwait(
            bookSource = bookSource,
            book = book,
            chapter = chapter,
            explicitDownload = queue.isExplicitDownload(chapter.index),
            onProgress = { completed, total ->
                reportImageDownloadProgress(chapter, completed, total)
            },
        )
    }

    /**
     * 同一章的正文只发一次请求，每个等待方各自带 deadline。
     *
     * 读者 30s 到期只结束自己这次等待（返回 [ChapterLoadResult.Timeout]），底层请求继续为预取
     * 或朗读跑完；等它成功后读者点「重试」会直接命中缓存，不会重复联网。
     *
     * 这条路径取代了原来的 `downloadAwait`：那个版本没有超时，失败时还把错误文案当正文返回。
     */
    suspend fun loadAwait(chapter: BookChapter, deadlineMs: Long): ChapterLoadResult =
        contentLoader.load(chapter.index, deadlineMs) { fetchContent(chapter) }

    /** 真正发请求的那一份工作，同章并发时只被执行一次。 */
    private suspend fun fetchContent(chapter: BookChapter): String {
        try {
            val content = repository.downloadContentAwait(bookSource, book, chapter)
            try {
                ensureChapterImagesCached(chapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 图片没缓存完不影响正文可读，不能因此把整章判失败
                AppLog.put("章节图片缓存失败: ${chapter.title}", e)
            }
            onSuccess(chapter)
            ReadBook.downloadedChapters.add(chapter.index)
            ReadBook.downloadFailChapters.remove(chapter.index)
            return content
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(chapter, e)
            ReadBook.downloadFailChapters[chapter.index] =
                (ReadBook.downloadFailChapters[chapter.index] ?: 0) + 1
            throw e
        }
    }

    fun download(
        scope: CoroutineScope,
        chapter: BookChapter,
        semaphore: Semaphore?,
        resetPageOffset: Boolean = false,
        preserveReadAloudPosition: Boolean = false,
        /** 读者正在等这一章：用阅读超时，失败后自动重试一次。 */
        readingChapter: Boolean = false,
        retryCount: Int = 0,
    ): Boolean {
        if (!markChapterDownloadStarted(chapter.index)) {
            // Chapter is already in onDownloadSet. Check if the task is actually alive.
            val hasLiveTask = synchronized(this) {
                chapterTasks.containsKey(chapter.index)
            }
            if (!hasLiveTask) {
                // Stale entry: onDownloadSet has the index but no live task.
                // Clean up and retry.
                synchronized(this) {
                    onDownloadSet.remove(chapter.index)
                }
                notifyDownloadSetChanged()
                if (!markChapterDownloadStarted(chapter.index)) {
                    markPendingReadRequest(
                        chapter.index,
                        resetPageOffset,
                        preserveReadAloudPosition,
                    )
                    return false
                }
            } else {
                markPendingReadRequest(
                    chapter.index,
                    resetPageOffset,
                    preserveReadAloudPosition,
                )
                return true
            }
        }
        val task = repository.downloadContentTask(
            scope = scope,
            bookSource = bookSource,
            book = book,
            chapter = chapter,
            start = CoroutineStart.LAZY,
            context = IO,
            executeContext = IO,
            semaphore = semaphore
        ).timeout(if (readingChapter) READ_DOWNLOAD_TIMEOUT_MS else CACHE_DOWNLOAD_TIMEOUT_MS)
        task.onSuccess { content ->
            // 正文先交给阅读器；缓存成功态等图片完成后再标记。
            // 在途等待方（markChapterDownloadStarted 返回 false 时登记的）的标志位
            // 合并进这一次下发，只排版一次。
            val pending = consumePendingReadRequest(chapter.index)
            downloadFinish(
                chapter,
                content,
                pending?.resetPageOffset ?: resetPageOffset,
                preserveReadAloudPosition =
                    pending?.preserveReadAloudPosition ?: preserveReadAloudPosition,
            )
            try {
                ensureChapterImagesCached(chapter)
                onSuccess(chapter)
                ReadBook.downloadedChapters.add(chapter.index)
                ReadBook.downloadFailChapters.remove(chapter.index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(chapter, e)
                ReadBook.downloadFailChapters[chapter.index] =
                    (ReadBook.downloadFailChapters[chapter.index] ?: 0) + 1
                // 不覆盖已展示的正文
            }
        }.onError {
            onError(chapter, it)
            ReadBook.downloadFailChapters[chapter.index] =
                (ReadBook.downloadFailChapters[chapter.index] ?: 0) + 1
            if (readingChapter && retryCount < READ_DOWNLOAD_RETRY_LIMIT && isCurrentReadingChapter(chapter)) {
                // 先别把失败文案交给阅读页：重试一次再决定。读者仍在等这一章，
                // 一次抖动就退化成错误页会白白让章节停在那里。
                AppLog.putDebug(
                    "正文加载失败,自动重试一次\n${book.name}-${chapter.title}:${it.localizedMessage}"
                )
                download(
                    scope = scope,
                    chapter = chapter,
                    semaphore = semaphore,
                    resetPageOffset = resetPageOffset,
                    preserveReadAloudPosition = preserveReadAloudPosition,
                    readingChapter = true,
                    retryCount = retryCount + 1,
                )
            } else {
                // F05：失败不再以「正文」形式下发错误串——错误进 msg 由失败卡片
                // 接管（重试/换源可达），邻章预取失败静默跳过，等下一次加载再试。
                chapterLoadFailed(chapter, downloadFailureText(it))
            }
        }.onCancel {
            onCancel(chapter.index, requeue = false)
            downloadFinish(
                chapter,
                "download canceled",
                resetPageOffset,
                canceled = true,
                preserveReadAloudPosition = preserveReadAloudPosition,
            )
        }.onFinally {
            if (chapterTasks[chapter.index] === task) {
                chapterTasks.remove(chapter.index)
            }
            host.onTaskQueuesChanged(book.bookUrl)
        }
        // 先登记再启动：两步之间到达的读请求会看到 chapterTasks 里没有这个 index，
        // 按「陈旧条目」清掉标记并再起一个任务，同一章会并发两次请求。
        synchronized(this) {
            chapterTasks[chapter.index] = task
        }
        task.start()
        return true
    }

    @Synchronized
    private fun markChapterDownloadStarted(index: Int): Boolean {
        if (onDownloadSet.contains(index)) return false
        onDownloadSet.add(index)
        queue.removeChapter(index)
        notifyDownloadSetChanged()
        return true
    }

    @Synchronized
    private fun markPendingReadRequest(
        index: Int,
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean,
    ) {
        pendingReadRequestMap[index] = mergePendingReadRequest(
            previous = pendingReadRequestMap[index],
            resetPageOffset = resetPageOffset,
            preserveReadAloudPosition = preserveReadAloudPosition,
        )
    }

    @Synchronized
    private fun consumePendingReadRequest(index: Int): PendingReadRequest? {
        return pendingReadRequestMap.remove(index)
    }

    private fun emitPendingReadContent(chapter: BookChapter, content: String) {
        val request = consumePendingReadRequest(chapter.index) ?: return
        downloadFinish(
            chapter,
            content,
            request.resetPageOffset,
            preserveReadAloudPosition = request.preserveReadAloudPosition,
        )
    }

    /**
     * 章节装载失败的统一出口（F05）：错误只进 msg，由失败卡片接管（重试/换源可达），
     * 不再把错误文案当正文排版。只有读者正在等的这一章才写 msg；邻章预取失败
     * 静默结束这次加载，等下一次加载再试。在途等待方就地结束，不走正文通道。
     */
    private fun chapterLoadFailed(chapter: BookChapter, message: String) {
        consumePendingReadRequest(chapter.index)
        if (ReadBook.book?.bookUrl != book.bookUrl) return
        ReadBook.removeLoading(chapter.index)
        if (chapter.index == ReadBook.durChapterIndex) {
            ReadBook.upMsg(message)
        }
    }

    /**
     * 这次失败的是不是读者正等着的这一章。只有它值得立刻重试：邻章预取失败可以等后台重排，
     * 用户换了章或退出了阅读页就更不该再发一次请求。
     */
    private fun isCurrentReadingChapter(chapter: BookChapter): Boolean =
        ReadBook.book?.bookUrl == book.bookUrl && chapter.index == ReadBook.durChapterIndex

    /** 超时抛的是 `TimeoutCancellationException`，`localizedMessage` 是底层英文，换成可读文案。 */
    private fun downloadFailureText(error: Throwable): String {
        val reason = if (error is TimeoutCancellationException) "加载超时" else error.localizedMessage
        return "获取正文失败\n$reason"
    }

    private fun downloadFinish(
        chapter: BookChapter,
        content: String,
        resetPageOffset: Boolean = false,
        canceled: Boolean = false,
        preserveReadAloudPosition: Boolean = false,
    ) {
        if (ReadBook.book?.bookUrl == book.bookUrl) {
            ReadBook.contentLoadFinish(
                book = book,
                chapter = chapter,
                content = content,
                resetPageOffset = resetPageOffset,
                canceled = canceled,
                preserveReadAloudPosition = preserveReadAloudPosition,
            )
        }
    }
}

internal data class PendingReadRequest(
    val resetPageOffset: Boolean,
    val preserveReadAloudPosition: Boolean,
)

internal fun mergePendingReadRequest(
    previous: PendingReadRequest?,
    resetPageOffset: Boolean,
    preserveReadAloudPosition: Boolean,
): PendingReadRequest = PendingReadRequest(
    resetPageOffset = previous?.resetPageOffset == true || resetPageOffset,
    preserveReadAloudPosition =
        (previous?.preserveReadAloudPosition ?: true) && preserveReadAloudPosition,
)
