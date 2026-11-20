package io.legado.app.domain.model

data class BackupCategoryResult(
    val categoryId: String,
    val itemCount: Int,
)

data class BackupOperationResult(
    val success: Boolean,
    val categories: List<BackupCategoryResult> = emptyList(),
    val message: String? = null,
    val webDavFailureKind: WebDavFailureKind? = null,
)
