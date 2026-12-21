package io.legado.app.help.storage

import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreMode
import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreModeResolverTest {

    @Test
    fun `global merge and application-first modes apply to every category`() {
        assertEquals(
            RestoreMode.USE_BACKUP,
            RestoreModeResolver.resolve(RestoreMode.USE_BACKUP, "bookSource", emptyMap()),
        )
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(RestoreMode.KEEP_APPLICATION, "bookSource", emptyMap()),
        )
    }

    @Test
    fun `global clear mode overrides category choices`() {
        assertEquals(
            RestoreMode.CLEAR_THEN_RESTORE,
            RestoreModeResolver.resolve(
                RestoreMode.CLEAR_THEN_RESTORE,
                "bookSource",
                mapOf("bookSource" to RestoreMode.USE_BACKUP),
            ),
        )
    }

    @Test
    fun `category mode supports application-first and backup-first`() {
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.KEEP_APPLICATION),
            ),
        )
        assertEquals(
            RestoreMode.USE_BACKUP,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.USE_BACKUP),
            ),
        )
    }

    @Test
    fun `custom category defaults to application-first and rejects clear`() {
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(RestoreMode.BY_CATEGORY, "bookSource", emptyMap()),
        )
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolve(
                RestoreMode.BY_CATEGORY,
                "bookSource",
                mapOf("bookSource" to RestoreMode.CLEAR_THEN_RESTORE),
            ),
        )
    }

    @Test
    fun `associated hidden resource mode tracks dependent categories in BY_CATEGORY mode`() {
        assertEquals(
            RestoreMode.USE_BACKUP,
            RestoreModeResolver.resolveAssociatedResourceMode(
                globalMode = RestoreMode.BY_CATEGORY,
                resourceCategory = "configResources",
                categoryModes = mapOf("themeConfig" to RestoreMode.USE_BACKUP),
                dependentCategoryNeedsRestore = true,
            ),
        )
        assertEquals(
            RestoreMode.KEEP_APPLICATION,
            RestoreModeResolver.resolveAssociatedResourceMode(
                globalMode = RestoreMode.BY_CATEGORY,
                resourceCategory = "configResources",
                categoryModes = emptyMap(),
                dependentCategoryNeedsRestore = false,
            ),
        )
        assertEquals(
            RestoreMode.CLEAR_THEN_RESTORE,
            RestoreModeResolver.resolveAssociatedResourceMode(
                globalMode = RestoreMode.CLEAR_THEN_RESTORE,
                resourceCategory = "backgroundResources",
                categoryModes = emptyMap(),
                dependentCategoryNeedsRestore = false,
            ),
        )
    }

    @Test
    fun `default selected categories include explicit empty categories only in CLEAR_THEN_RESTORE`() {
        val categories = linkedMapOf(
            "bookshelf" to 5,
            "bookmark" to 0,
            "themeConfig" to 2,
            "configResources" to 3,
            "bookSource" to 1,
            "rssSource" to 1,
        )
        val deps = mapOf("themeConfig" to setOf("configResources"))

        val mergeSelected = RestoreModeResolver.selectDefaultRestoreCategories(
            categories = categories,
            emptyCategories = setOf("bookmark"),
            missingCategories = setOf("bookSource"),
            ignoredCategories = setOf("rssSource"),
            associatedResourceCategoryIds = setOf("configResources", "backgroundResources"),
            resourceDependencies = deps,
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(setOf("bookshelf", "themeConfig", "configResources"), mergeSelected)

        val clearSelected = RestoreModeResolver.selectDefaultRestoreCategories(
            categories = categories,
            emptyCategories = setOf("bookmark"),
            missingCategories = setOf("bookSource"),
            ignoredCategories = setOf("rssSource"),
            associatedResourceCategoryIds = setOf("configResources", "backgroundResources"),
            resourceDependencies = deps,
            mode = RestoreMode.CLEAR_THEN_RESTORE,
        )
        assertEquals(setOf("bookshelf", "bookmark", "themeConfig", "configResources"), clearSelected)
    }

    @Test
    fun `empty backup keeping local data resolves to UNCHANGED rather than EMPTY`() {
        assertEquals(
            RestoreCategoryStatus.EMPTY,
            resolveRestoreCategoryStatus(
                isSelected = true,
                isIgnored = false,
                hasFailure = false,
                manifestStatus = BACKUP_MANIFEST_STATUS_EMPTY,
                backupCount = 0,
                unchanged = true,
                afterCount = 0,
            ),
        )
        assertEquals(
            RestoreCategoryStatus.UNCHANGED,
            resolveRestoreCategoryStatus(
                isSelected = true,
                isIgnored = false,
                hasFailure = false,
                manifestStatus = BACKUP_MANIFEST_STATUS_EMPTY,
                backupCount = 0,
                unchanged = true,
                afterCount = 12,
            ),
        )
    }

    @Test
    fun `batch restore mode targets include zero-count categories when all non-empty or none selected`() {
        val available = setOf(
            "bookshelf",
            "bookmark",
            "bookGroup",
            "bookSource",
            "rssSource",
            "configResources",
        )
        val empty = setOf("bookmark")
        val missing = setOf("bookSource")
        val ignored = setOf("rssSource")
        val associated = setOf("configResources", "backgroundResources")

        assertEquals(
            setOf("bookshelf", "bookmark", "bookGroup"),
            RestoreModeResolver.resolveBatchRestoreModeTargets(
                availableCategories = available,
                selectedCategories = setOf("bookshelf", "bookGroup", "configResources"),
                emptyCategories = empty,
                missingCategories = missing,
                ignoredCategories = ignored,
                associatedResourceCategoryIds = associated,
            ),
        )
        assertEquals(
            setOf("bookshelf"),
            RestoreModeResolver.resolveBatchRestoreModeTargets(
                availableCategories = available,
                selectedCategories = setOf("bookshelf", "configResources"),
                emptyCategories = empty,
                missingCategories = missing,
                ignoredCategories = ignored,
                associatedResourceCategoryIds = associated,
            ),
        )
        assertEquals(
            setOf("bookshelf", "bookmark", "bookGroup"),
            RestoreModeResolver.resolveBatchRestoreModeTargets(
                availableCategories = available,
                selectedCategories = emptySet(),
                emptyCategories = empty,
                missingCategories = missing,
                ignoredCategories = ignored,
                associatedResourceCategoryIds = associated,
            ),
        )
    }

    @Test
    fun `direct restore categories mirror default selection and fall back to missing only when all fail`() {
        val categories = linkedMapOf(
            "bookshelf" to 5,
            "server" to 0,
            "highlightRule" to 0,
            "bookSource" to 1,
            "themeConfig" to 2,
            "configResources" to 3,
        )
        val deps = mapOf("themeConfig" to setOf("configResources"))
        val associated = setOf("backgroundResources", "configResources")

        val mergeResolved = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = categories,
            emptyCategories = setOf("server"),
            missingCategories = setOf("highlightRule"),
            ignoredCategories = setOf("bookSource"),
            associatedResourceCategoryIds = associated,
            resourceDependencies = deps,
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(setOf("bookshelf", "themeConfig", "configResources"), mergeResolved)

        val clearResolved = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = categories,
            emptyCategories = setOf("server"),
            missingCategories = setOf("highlightRule"),
            ignoredCategories = setOf("bookSource"),
            associatedResourceCategoryIds = associated,
            resourceDependencies = deps,
            mode = RestoreMode.CLEAR_THEN_RESTORE,
        )
        assertEquals(setOf("bookshelf", "server", "themeConfig", "configResources"), clearResolved)

        val allMissingResolved = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = mapOf("bookshelf" to 0, "bookSource" to 0),
            emptyCategories = emptySet(),
            missingCategories = setOf("bookshelf", "bookSource"),
            ignoredCategories = setOf("bookSource"),
            associatedResourceCategoryIds = associated,
            resourceDependencies = deps,
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(setOf("bookshelf"), allMissingResolved)

        val allEmptyResolved = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = mapOf("server" to 0, "bookmark" to 0),
            emptyCategories = setOf("server", "bookmark"),
            missingCategories = emptySet(),
            ignoredCategories = emptySet(),
            associatedResourceCategoryIds = associated,
            resourceDependencies = deps,
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(emptySet<String>(), allEmptyResolved)
    }

    @Test
    fun `invalid categories are excluded from default selection, batch targets, and direct restore when valid categories exist`() {
        val categories = linkedMapOf(
            "bookshelf" to 5,
            "bookmark" to 0,
            "bookGroup" to 2,
            "bookSource" to 0,
        )

        val clearSelected = RestoreModeResolver.selectDefaultRestoreCategories(
            categories = categories,
            emptyCategories = setOf("bookmark"),
            missingCategories = emptySet(),
            invalidCategories = setOf("bookSource"),
            ignoredCategories = emptySet(),
            associatedResourceCategoryIds = emptySet(),
            resourceDependencies = emptyMap(),
            mode = RestoreMode.CLEAR_THEN_RESTORE,
        )
        assertEquals(setOf("bookshelf", "bookmark", "bookGroup"), clearSelected)

        val batchTargets = RestoreModeResolver.resolveBatchRestoreModeTargets(
            availableCategories = categories.keys,
            selectedCategories = emptySet(),
            emptyCategories = setOf("bookmark"),
            missingCategories = emptySet(),
            invalidCategories = setOf("bookSource"),
            ignoredCategories = emptySet(),
            associatedResourceCategoryIds = emptySet(),
        )
        assertEquals(setOf("bookshelf", "bookmark", "bookGroup"), batchTargets)

        val directWithValid = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = categories,
            emptyCategories = setOf("bookmark"),
            missingCategories = emptySet(),
            invalidCategories = setOf("bookSource"),
            ignoredCategories = emptySet(),
            associatedResourceCategoryIds = emptySet(),
            resourceDependencies = emptyMap(),
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(setOf("bookshelf", "bookGroup"), directWithValid)

        val directAllInvalid = RestoreModeResolver.resolveDirectRestoreCategories(
            categories = mapOf("bookshelf" to 0, "bookSource" to 0),
            emptyCategories = emptySet(),
            missingCategories = emptySet(),
            invalidCategories = setOf("bookshelf", "bookSource"),
            ignoredCategories = setOf("bookSource"),
            associatedResourceCategoryIds = emptySet(),
            resourceDependencies = emptyMap(),
            mode = RestoreMode.USE_BACKUP,
        )
        assertEquals(setOf("bookshelf"), directAllInvalid)
    }
}
