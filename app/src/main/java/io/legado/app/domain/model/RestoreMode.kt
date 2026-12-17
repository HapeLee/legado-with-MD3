package io.legado.app.domain.model

/** 恢复类别的整体策略。按类别细分的选择由调用方额外传入。 */
enum class RestoreMode {
    /** 按稳定身份合并备份，保留应用独有记录。 */
    USE_BACKUP,
    /** 应用已有记录优先，只补充应用缺少的备份记录。 */
    KEEP_APPLICATION,
    /** 按类别选择恢复方式，类别策略由 categoryModes 提供。 */
    BY_CATEGORY,
    /** 清空所选且备份明确包含的类别，再完整导入备份。 */
    CLEAR_THEN_RESTORE,
}
