package io.legado.app.domain.model

/** 备份与恢复过程阶段，具体显示文案由界面本地化。 */
enum class BackupRestoreStage {
    PREPARE,
    EXPORT_DATABASE,
    GENERATE_MANIFEST,
    GENERATE_ZIP,
    WRITE_LOCAL,
    UPLOAD_WEBDAV,
    READ_BACKUP,
    RESTORE_DATABASE,
    RESTORE_CONFIG,
    RESTORE_RESOURCES,
    REFRESH_RUNTIME,
    COMPLETE,
}
