package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRestoreCategoryCatalogTest {

    @Test
    fun `catalog contains 33 unique categories with unique display names`() {
        val categories = BackupRestoreCategoryCatalog.categories
        assertEquals(33, categories.size)
        assertEquals(33, categories.map { it.id }.toSet().size)
        assertEquals(33, categories.map { it.displayName }.filter { it.isNotBlank() }.toSet().size)
    }

    @Test
    fun `groups are mutually disjoint and cover all categories`() {
        val dataIds = BackupRestoreCategoryCatalog.categories
            .filter { it.group == BackupRestoreCategoryCatalog.CategoryGroup.DATA }
            .mapTo(linkedSetOf()) { it.id }
        val configIds = BackupRestoreCategoryCatalog.configGroupCategoryIds
        val resourceIds = BackupRestoreCategoryCatalog.resourceGroupCategoryIds

        assertTrue((dataIds intersect configIds).isEmpty())
        assertTrue((dataIds intersect resourceIds).isEmpty())
        assertTrue((configIds intersect resourceIds).isEmpty())
        assertEquals(
            BackupRestoreCategoryCatalog.allCategoryIds.toSet(),
            dataIds + configIds + resourceIds,
        )
    }

    @Test
    fun `config and db ignore keys match catalog definitions`() {
        assertTrue(BackupConfig.configCategoryIds.all { it in BackupRestoreCategoryCatalog.configGroupCategoryIds })
        assertEquals(
            BackupConfig.dbIgnoreKeys.toSet(),
            BackupRestoreCategoryCatalog.dbIgnorableCategoryIds.toSet(),
        )
    }

    @Test
    fun `resource dependencies only reference associated resource categories`() {
        val associated = BackupRestoreCategoryCatalog.associatedResourceCategoryIds
        assertEquals(setOf("backgroundResources", "configResources"), associated)
        BackupRestoreCategoryCatalog.resourceDependenciesByCategory.values.flatten().forEach { dep ->
            assertTrue("Unexpected resource dependency: $dep", dep in associated)
        }
    }

    @Test
    fun `resource directory names match backup directory constants`() {
        assertEquals(
            mapOf(
                "bubblePackages" to Backup.bubblePackagesDirName,
                "backgroundResources" to Backup.backgroundDirName,
                "configResources" to Backup.configResourceDirName,
            ),
            BackupRestoreCategoryCatalog.resourceDirByCategoryId,
        )
    }

    @Test
    fun `manifest codec round-trips every catalog category display name`() {
        BackupRestoreCategoryCatalog.allCategoryIds.forEach { id ->
            val displayName = BackupManifestCodec.displayNameForCategory(id)
            assertEquals(id, BackupManifestCodec.categoryIdForDisplayName(displayName))
        }
    }
}
