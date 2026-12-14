package io.legado.app.help.readaloud.playback

import androidx.annotation.VisibleForTesting
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一句音频的临时文件与提交。
 *
 * 三条约束缺一条，播放侧就可能在正式名下读到半截文件：
 *
 * 1. 每路合成用自己的临时路径。共用固定名时，两路会拿到同一个 [File]，
 *    后者的 `output.delete()` 直接删掉前者正在写的那份。
 * 2. 同一句的合成串行。分片锁固定数量，不随句数增长，也不会因为某一句释放而失效——
 *    「用完就删锁对象」的实现会让排在后面的那一方与新来的一方各拿一把锁。
 * 3. 提交按同目录原子替换。原地复制目标会在复制期间暴露中间态，
 *    而播放侧的命中判定只看长度，认下它就会报 Source error 跳过整句。
 *
 * 与 [ReadAloudAudioStore.saveFrom] 是同一套做法，区别只在这里的源文件由 TTS 引擎直接写出。
 */
class SpeakFilePublisher(
    private val folder: () -> File,
) {

    /**
     * 固定分片：碰撞只让两句排队，不影响正确性。
     *
     * 不用「按句建锁、用完即删」：释放锁与删除锁对象之间有空档，
     * 新来的调用方会新建一把锁，和仍在执行的等待方并发。
     */
    private val locks = Array(LOCK_SLOTS) { Mutex() }

    /** 同一句串行：调用方在 [block] 里做「查缓存 → 合成 → 提交」整段。 */
    suspend fun <T> withLock(fileName: String, block: suspend () -> T): T =
        locks[slotOf(fileName)].withLock { block() }

    private fun slotOf(fileName: String): Int =
        (fileName.hashCode() and Int.MAX_VALUE) % locks.size

    /** 正式名：播放与清理都以它为准。 */
    fun target(fileName: String): File = File(folder(), "$fileName.mp3")

    /**
     * 合成中间文件，每次一个全新路径。
     *
     * 目录不存在时先建（服务起手、缓存被清之后都可能被删掉）。
     */
    fun createPart(): File {
        val dir = folder()
        if (!dir.isDirectory) dir.mkdirs()
        return File.createTempFile(PART_PREFIX, PART_SUFFIX, dir)
    }

    /**
     * 把写完的临时文件换成正式名。
     *
     * 零字节或替换失败都返回 false，临时文件就地清掉，正式名保持原状——
     * 失败也不能让播放侧拿到一个看起来存在的空壳。
     */
    fun commit(fileName: String, part: File): Boolean {
        if (part.length() <= 0L) {
            part.delete()
            return false
        }
        val dir = folder()
        if (!dir.isDirectory) dir.mkdirs()
        return runCatching {
            move(part, target(fileName))
            true
        }.getOrElse {
            part.delete()
            false
        }
    }

    /**
     * 同目录替换。
     *
     * [StandardCopyOption.ATOMIC_MOVE] 在个别外置存储上不被支持，此时退回普通移动：
     * 同目录内仍是 rename 语义，不会暴露中间态。
     */
    private fun move(part: File, target: File) {
        try {
            Files.move(
                part.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                part.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    @VisibleForTesting
    internal fun lockSlotCount(): Int = locks.size

    private companion object {
        const val LOCK_SLOTS = 64
        const val PART_PREFIX = "speak-"
        const val PART_SUFFIX = ".part"
    }
}
