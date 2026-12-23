package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BookSourceCallbackGateway
import io.legado.app.domain.gateway.LocalBookGateway
import io.legado.app.domain.repository.BookDomainRepository
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore

class DeleteBooksUseCase(
    private val bookRepository: BookDomainRepository,
    private val localBookGateway: LocalBookGateway,
    private val bookSourceCallbackGateway: BookSourceCallbackGateway
) {

    suspend fun execute(bookUrls: Set<String>, deleteOriginal: Boolean): List<String> {
        if (bookUrls.isEmpty()) return emptyList()
        val books = bookRepository.getDeletableBooks(bookUrls)
        books.forEach { book ->
            if (book.isLocal) {
                localBookGateway.deleteBook(book.bookUrl, deleteOriginal)
            } else {
                bookSourceCallbackGateway.onDeleteFromShelf(book.bookUrl)
            }
            bookRepository.deleteChaptersByBook(book.bookUrl)
        }
        bookRepository.deleteBooks(books.map { it.bookUrl }.toSet())
        // 记录行已在删书事务里清掉，下载区的音频文件还留在盘上，这里按目录收尾。
        books.forEach { ReadAloudAudioStore.deleteAudioDir(it.bookUrl) }
        return books.map { it.bookUrl }
    }
}
