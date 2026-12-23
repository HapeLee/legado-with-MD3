package io.legado.app.domain.usecase

import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * 听书下载面板的读写入口。
 *
 * 对账写盘、列表查询和删章都收在这里，Compose 弹层不再直接调用 [ReadAloudAudioStore]。
 */
class ReadAloudAudioDownloadUseCase {

    val progress: StateFlow<ReadAloudAudioStore.Progress>
        get() = ReadAloudAudioStore.progress

    /**
     * 对齐记录与磁盘后返回当前书的已下载章节。
     *
     * 下载进行中对账会跟刚落盘的句子打架，只在停下来的间隙对账。
     */
    suspend fun load(bookUrl: String): List<ReadAloudAudioDownload> =
        withContext(Dispatchers.IO) {
            if (!ReadAloudAudioStore.progress.value.running) {
                ReadAloudAudioStore.reconcile(bookUrl)
            }
            ReadAloudAudioStore.list(bookUrl)
        }

    suspend fun delete(bookUrl: String, chapterIndex: Int): Int =
        withContext(Dispatchers.IO) {
            ReadAloudAudioStore.delete(bookUrl, chapterIndex)
        }
}