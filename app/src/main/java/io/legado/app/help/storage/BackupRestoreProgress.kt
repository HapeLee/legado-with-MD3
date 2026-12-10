package io.legado.app.help.storage

import io.legado.app.domain.model.BackupRestoreProgress
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 备份与恢复过程事件总线，不回放旧操作的进度。 */
object BackupRestoreProgressBus {
    private val _events = MutableSharedFlow<BackupRestoreProgress>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun emit(progress: BackupRestoreProgress) {
        _events.tryEmit(progress)
    }
}
