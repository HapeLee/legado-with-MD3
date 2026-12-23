package io.legado.app.help.readaloud.playback

import android.media.MediaMetadataRetriever
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * 听书音频的下载区。
 *
 * 文件按书放在 `filesDir/readAloudAudio/<bookUrl 的 md5>/`，文件名沿用朗读缓存那一套
 * （引擎 + 语速 + 句子文本的 md5，`.mp3`）。正因为名字一致，朗读侧只要在这两个目录里
 * 找到同名文件就直接播，不用再联网——「下载过的章节点朗读就是播下载好的」。
 *
 * 为什么不共用 `externalCacheDir/httpTTS`：那一个是**缓存**，退出朗读会按设置清、
 * 系统存储紧张也会回收，下载的东西不能被清掉；而且删除要能精确到章，所以文件名清单
 * 记在 `read_aloud_audio_downloads` 表里（文件名是内容哈希，反推不出属于哪一章）。
 */
object ReadAloudAudioStore {

    /** 占位必须与资源内容一致，真实短音频可能恰好具有相同字节数。 */
    private val silentSoundBytes by lazy {
        appCtx.resources.openRawResource(R.raw.silent_sound).use { it.readBytes() }
    }

    /** 同一目标串行提交；固定数量的锁避免为每个句子永久保留一份锁对象。 */
    private val fileLocks = Array(32) { Any() }

    /** 对账、记录与删除共用一把锁：避免对账拿着旧快照覆盖下载刚写入的记录。 */
    private val storeMutex = Mutex()

    /**
     * 单文件时长探测（毫秒）。下载记录要写出「这一章一共几秒」，解码失败一律返回 0，
     * 不让一个坏文件把整章记录写失败。测试可替换成确定性桩。
     */
    internal var durationProbe: (File) -> Long = ::probeDurationMs

    private fun probeDurationMs(file: File): Long = runCatching {
        if (!file.isFile || file.length() <= 0L) return@runCatching 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrDefault(0L)

    /** 这份文件是不是无声占位（不是真音频）。 */
    fun isSilentPlaceholder(file: File?): Boolean {
        if (file == null || !file.isFile) return false
        val placeholder = silentSoundBytes
        if (file.length() != placeholder.size.toLong()) return false
        return runCatching { file.readBytes().contentEquals(placeholder) }.getOrDefault(false)
    }

    /** 下载进度：章节和句子两条，界面要同时显示。 */
    data class Progress(
        val running: Boolean = false,
        val bookUrl: String = "",
        val chapterTotal: Int = 0,
        val chapterDone: Int = 0,
        val currentChapter: String = "",
        val sentenceTotal: Int = 0,
        val sentenceDone: Int = 0,
        val failed: Int = 0,
    ) {
        val chapterFraction: Float
            get() = if (chapterTotal <= 0) 0f else chapterDone.toFloat() / chapterTotal
        val sentenceFraction: Float
            get() = if (sentenceTotal <= 0) 0f else sentenceDone.toFloat() / sentenceTotal
    }

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress

    /** 开一批下载：只写内存状态，界面点下按钮立刻就能看到「进行中」。 */
    fun beginDownload(bookUrl: String, chapterTotal: Int) {
        _progress.value = Progress(
            running = true,
            bookUrl = bookUrl,
            chapterTotal = chapterTotal.coerceAtLeast(1),
        )
    }

    /**
     * 进度一律走原子改写。
     *
     * 章级（一章开始/结束）和句级（每合成完一句）更新来自不同协程，
     * 「读 value 再 copy 回去」会互相覆盖：章数回退、失败数被旧快照抹掉。
     */
    fun updateProgress(transform: (Progress) -> Progress) {
        _progress.update(transform)
    }

    fun finishProgress() {
        _progress.update { it.copy(running = false) }
    }

    private fun dirOf(bookUrl: String): File = File(
        appCtx.filesDir,
        "readAloudAudio".plus(File.separator).plus(MD5Utils.md5Encode16(bookUrl)),
    )

    /** 这一句已经下载好的音频；没有、半截文件、无声占位都返回 null。 */
    fun downloadedFile(bookUrl: String?, fileName: String): File? {
        if (bookUrl.isNullOrEmpty()) return null
        val file = File(dirOf(bookUrl), "$fileName.mp3")
        return file.takeIf { it.isFile && it.length() > 0L && !isSilentPlaceholder(it) }
    }

    /** 当前章是否有下载记录；回放只在确有本地副本可查时才探测回落音色键。 */
    suspend fun hasDownload(bookUrl: String?, chapterIndex: Int): Boolean =
        !bookUrl.isNullOrEmpty() && appDb.readAloudAudioDownloadDao.getOne(bookUrl, chapterIndex) != null

    /** 把合成在缓存目录里的那份复制进下载区（缓存会被清，下载区不会）。 */
    fun saveFrom(bookUrl: String, fileName: String, source: File): File? {
        val dir = dirOf(bookUrl)
        val target = File(dir, "$fileName.mp3")
        val lock = fileLocks[(target.absolutePath.hashCode() and Int.MAX_VALUE) % fileLocks.size]
        return synchronized(lock) {
            try {
                if (target.isFile && target.length() > 0L && !isSilentPlaceholder(target)) {
                    return@synchronized target
                }
                val sourceSize = source.length()
                if (!source.isFile || sourceSize <= 0L || isSilentPlaceholder(source)) {
                    // 源本身不可用（合成没产出），不是磁盘问题，重试也没用。
                    return@synchronized null
                }
                if (!dir.isDirectory && !dir.mkdirs()) {
                    AppLog.put("听书下载区不可用，无法创建目录：${dir.absolutePath}")
                    return@synchronized null
                }
                val part = File.createTempFile("audio-", ".part", dir)
                try {
                    source.inputStream().use { input ->
                        FileOutputStream(part).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                    if (part.length() != sourceSize || isSilentPlaceholder(part)) {
                        // 复制结果与源不一致：可能是磁盘写满或写入被截断，重试一次有意义。
                        AppLog.put(
                            "听书音频写入不完整：期望 ${sourceSize}B 实得 ${part.length()}B（$fileName）"
                        )
                        return@synchronized null
                    }
                    // 与图片文件提交保持一致：同目录原子替换，失败保留原文件，不暴露复制中的半文件。
                    Files.move(part.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                    target
                } finally {
                    part.delete()
                }
            } catch (error: Exception) {
                // 磁盘满、无权限这类错误原先与「校验不一致」一起被 getOrNull 吞掉，
                // 上层只会继续重新合成同一句，越写越满却看不到原因。
                AppLog.put("听书音频保存失败：${error.localizedMessage}", error)
                null
            }
        }
    }

    suspend fun list(bookUrl: String): List<ReadAloudAudioDownload> =
        appDb.readAloudAudioDownloadDao.getForBook(bookUrl)

    suspend fun downloadedChapters(bookUrl: String): Set<Int> =
        appDb.readAloudAudioDownloadDao.getDownloadedChapters(bookUrl).toSet()

    /** 订阅：目录页的听书下载图标要跟着下载进度亮起来。 */
    fun flowDownloadedChapters(bookUrl: String): Flow<Set<Int>> =
        appDb.readAloudAudioDownloadDao.flowDownloadedChapters(bookUrl).map { it.toSet() }

    fun flowDownloadRecords(bookUrl: String): Flow<List<ReadAloudAudioDownload>> =
        appDb.readAloudAudioDownloadDao.flowForBook(bookUrl)

    suspend fun record(
        bookUrl: String, chapterIndex: Int, title: String, files: List<String>, totalSentences: Int,
    ) = storeMutex.withLock {
        val dir = dirOf(bookUrl)
        val audioFiles = files.map { File(dir, "$it.mp3") }
        appDb.readAloudAudioDownloadDao.upsert(
            ReadAloudAudioDownload(
                bookUrl = bookUrl,
                chapterIndex = chapterIndex,
                title = title,
                files = files.joinToString(","),
                createTime = System.currentTimeMillis(),
                expectedSentenceCount = totalSentences,
                totalBytes = audioBytesOf(audioFiles),
                totalDurationMs = audioFiles.sumOf { durationProbe(it) },
            )
        )
    }

    /** 删掉一章的下载音频与记录，返回删掉的句子数。 */
    suspend fun delete(bookUrl: String, chapterIndex: Int): Int = storeMutex.withLock {
        val row = appDb.readAloudAudioDownloadDao.getOne(bookUrl, chapterIndex) ?: return@withLock 0
        val dir = dirOf(bookUrl)
        row.fileNames.forEach { File(dir, "$it.mp3").delete() }
        appDb.readAloudAudioDownloadDao.delete(bookUrl, chapterIndex)
        row.sentenceCount
    }

    /** 删掉若干章的下载音频，返回删掉的句子数（目录页长按菜单用）。 */
    suspend fun deleteChapters(bookUrl: String, chapterIndices: Collection<Int>): Int =
        chapterIndices.sumOf { delete(bookUrl, it) }

    /**
     * 删掉一本书的整个下载音频目录，返回是否清掉了东西。
     *
     * 删书路径上 `read_aloud_audio_downloads` 的行已经在删书事务里清掉（见
     * `BookAssetsCleaner`），此时已经拿不到文件名清单，只能整目录删；目录名是
     * bookUrl 的 md5，与记录无关，所以可行。不在这里删的话，这些文件再没有人
     * 认领，会一直占着盘。
     */
    fun deleteAudioDir(bookUrl: String): Boolean =
        dirOf(bookUrl).deleteRecursively()

    /** 整本书的下载音频全清（书架/缓存管理里用）。 */
    suspend fun deleteBook(bookUrl: String): Int = storeMutex.withLock {
        val rows = appDb.readAloudAudioDownloadDao.getForBook(bookUrl)
        val dir = dirOf(bookUrl)
        rows.flatMap { it.fileNames }.forEach { File(dir, "$it.mp3").delete() }
        appDb.readAloudAudioDownloadDao.deleteForBook(bookUrl)
        rows.sumOf { it.sentenceCount }
    }

    /** 一次对账的结果，用于日志与界面提示。 */
    data class ReconcileResult(
        /** 记录点名但盘上已经不在的句子数。 */
        val missingFiles: Int = 0,
        /** 盘上有、但没有任何记录认领的音频文件数。 */
        val orphanFiles: Int = 0,
        /** 半截文件数（一律删）。 */
        val partFiles: Int = 0,
        /** 一共释放的字节。 */
        val removedBytes: Long = 0,
        /** 修正过 files/字节/时长的记录数。 */
        val repairedRecords: Int = 0,
        /** 因为一句都不剩而整行删掉的记录数。 */
        val droppedRecords: Int = 0,
    ) {
        val changed: Boolean
            get() = missingFiles > 0 || orphanFiles > 0 || partFiles > 0 ||
                repairedRecords > 0 || droppedRecords > 0
    }

    /**
     * 让记录与磁盘对齐。
     *
     * 记录说「这一章下好了」，文件却可能被系统清理、被用户删掉、被第三方清理软件删掉；
     * 反过来，删除记录时漏删的文件会一直占盘。两条方向都在这一个函数里收口，并且判定
     * 「这个文件还算不算下载好的音频」的口径与 [downloadedFile] 完全一致（存在、非空、不是无声占位）。
     *
     * [orphanGraceMs]：刚落盘、还没来得及写记录的文件不能被当成孤儿删掉，所以只清「安静超过这个时长」的。
     */
    suspend fun reconcile(bookUrl: String, orphanGraceMs: Long = 60_000L): ReconcileResult =
        storeMutex.withLock {
        // 下载进行中不碰下载区：新落盘的文件要等整章结束才写记录，孤儿判定会误删。
        if (progress.value.running) return@withLock ReconcileResult()
        val dir = dirOf(bookUrl)
        val rows = appDb.readAloudAudioDownloadDao.getForBook(bookUrl)
        if (!dir.isDirectory) {
            // 目录整个没了，记录全部失效
            if (rows.isEmpty()) return@withLock ReconcileResult()
            appDb.readAloudAudioDownloadDao.deleteForBook(bookUrl)
            return@withLock ReconcileResult(droppedRecords = rows.size)
        }

        var missing = 0
        var repaired = 0
        var dropped = 0
        var removedBytes = 0L
        val referenced = mutableSetOf<String>()

        rows.forEach { row ->
            val present = row.fileNames.filter { name ->
                val file = File(dir, "$name.mp3")
                val usable = file.isFile && file.length() > 0L && !isSilentPlaceholder(file)
                if (!usable) missing++
                usable
            }
            if (present.isEmpty()) {
                removedBytes += row.totalBytes
                appDb.readAloudAudioDownloadDao.delete(bookUrl, row.chapterIndex)
                dropped++
                return@forEach
            }
            referenced += present
            if (present.size == row.fileNames.size) return@forEach
            // 章节预期句数保持原值：它表示「这一章本该有几句」，缺了就应当显示未下完
            val files = present.map { File(dir, "$it.mp3") }
            appDb.readAloudAudioDownloadDao.upsert(
                row.copy(
                    files = present.joinToString(","),
                    totalBytes = audioBytesOf(files),
                    totalDurationMs = files.sumOf { durationProbe(it) },
                )
            )
            repaired++
        }

        var orphan = 0
        var parts = 0
        val now = System.currentTimeMillis()
        // 调用方在进入前查过一次 running，这里再查一次：对账途中若用户刚开始听书下载，
        // 跳过孤儿/半截清理，避免把尚未写入记录的新文件或正在 copy 的 .part 删掉。
        if (!progress.value.running) {
            dir.listFiles()?.forEach { file ->
                // 扫描期间用户可能刚点下载：每处理一个文件前再确认一次，避免删掉新写入的 .part
                if (progress.value.running || !file.isFile) return@forEach
                when {
                    file.name.endsWith(".part") -> {
                        if (file.delete()) parts++
                    }
                    file.name.endsWith(".mp3") && file.name.removeSuffix(".mp3") !in referenced -> {
                        // 刚提交、记录还没写回的文件不能删，否则下载与对账打架
                        if (now - file.lastModified() < orphanGraceMs) return@forEach
                        val size = file.length()
                        if (file.delete()) {
                            orphan++
                            removedBytes += size
                        }
                    }
                }
            }
        }

        return@withLock ReconcileResult(
            missingFiles = missing,
            orphanFiles = orphan,
            partFiles = parts,
            removedBytes = removedBytes,
            repairedRecords = repaired,
            droppedRecords = dropped,
        )
    }

    /**
     * 对所有留有下载记录的书各做一次 [reconcile]，返回合计结果。
     *
     * 只在打开某本书的下载面板时对账，修不到用户没点开的书：磁盘文件被系统/清理软件删掉，
     * 或换机恢复只带回记录没带回音频时，目录页和面板会一直显示「已下载」。启动与恢复完成后
     * 各跑一次全量对账；播放进行中不调用（调用方自行判断）。
     */
    suspend fun reconcileAll(orphanGraceMs: Long = 60_000L): ReconcileResult =
        withContext(Dispatchers.IO) {
            val bookUrls = appDb.readAloudAudioDownloadDao.all().map { it.bookUrl }.distinct()
            if (bookUrls.isEmpty()) return@withContext ReconcileResult()
            var missing = 0
            var orphan = 0
            var parts = 0
            var removedBytes = 0L
            var repaired = 0
            var dropped = 0
            bookUrls.forEach { bookUrl ->
                val result = reconcile(bookUrl, orphanGraceMs)
                missing += result.missingFiles
                orphan += result.orphanFiles
                parts += result.partFiles
                removedBytes += result.removedBytes
                repaired += result.repairedRecords
                dropped += result.droppedRecords
            }
            ReconcileResult(
                missingFiles = missing,
                orphanFiles = orphan,
                partFiles = parts,
                removedBytes = removedBytes,
                repairedRecords = repaired,
                droppedRecords = dropped,
            )
        }
}

/** 这一批音频文件的总字节；缺失的文件按 0 计，不抛。 */
internal fun audioBytesOf(files: List<File>): Long =
    files.filter { it.isFile }.sumOf { it.length() }
