package io.legado.app.ui.book.read

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Main-thread owner of the visible window's trailing palette refresh. */
internal class ReaderThemeRefresh(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var pendingBook: String? = null
    private var pendingFingerprint: String? = null

    fun schedule(
        bookUrl: String,
        fingerprint: String,
        appliedFingerprint: String?,
        force: Boolean,
        refresh: suspend () -> Unit,
    ): Boolean {
        val pending = job?.isActive == true && pendingBook == bookUrl
        if (pending && fingerprint == pendingFingerprint) return true
        cancel()
        if (!force && !pending && fingerprint == appliedFingerprint) return false
        pendingBook = bookUrl
        pendingFingerprint = fingerprint
        job = scope.launch {
            delay(250)
            refresh()
        }
        return true
    }

    fun cancel() {
        job?.cancel()
        job = null
        pendingBook = null
        pendingFingerprint = null
    }
}
