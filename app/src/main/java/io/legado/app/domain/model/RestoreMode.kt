package io.legado.app.domain.model

/** 恢复类别的整体策略。按类别细分的选择由调用方额外传入。 */
enum class RestoreMode {
    USE_BACKUP,
    KEEP_APPLICATION,
    CLEAR_THEN_RESTORE,
}
