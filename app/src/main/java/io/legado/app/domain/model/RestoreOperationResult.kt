package io.legado.app.domain.model

data class RestoreCategoryResult(
    val categoryId: String,
    val backupCount: Int = 0,
    val beforeCount: Int = 0,
    val afterCount: Int = 0,
    val status: RestoreCategoryStatus,
)

enum class RestoreCategoryStatus {
    RESTORED,
    UNCHANGED,
    EMPTY,
    NOT_SELECTED,
    IGNORED,
    FAILED,
}

data class RestoreOperationResult(
    val success: Boolean,
    val categories: List<RestoreCategoryResult> = emptyList(),
    val message: String? = null,
)
