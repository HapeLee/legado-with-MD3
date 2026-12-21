package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

/** 恢复写入前展示的结构化摘要。 */
@Immutable
data class RestorePreview(
    val legacyFormat: Boolean,
    val categories: ImmutableMap<String, Int> = persistentMapOf(),
    val applicationCounts: ImmutableMap<String, Int> = persistentMapOf(),
    val emptyCategories: ImmutableSet<String> = persistentSetOf(),
    val missingCategories: ImmutableSet<String> = persistentSetOf(),
    val invalidCategories: ImmutableSet<String> = persistentSetOf(),
    val ignoredCategories: ImmutableSet<String> = persistentSetOf(),
)
