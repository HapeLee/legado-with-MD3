package io.legado.app.help.storage

import android.app.Application
import android.content.res.Configuration
import io.legado.app.R
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreOperationResult
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class RestoreFailureMessageTest {

    @Test
    fun `formatQuickRestoreToast uses locale punctuation in English and Chinese locales`() {
        val baseContext = RuntimeEnvironment.getApplication()
        val englishContext = baseContext.createConfigurationContext(
            Configuration(baseContext.resources.configuration).apply {
                setLocale(Locale.ENGLISH)
            }
        )
        val zhCnContext = baseContext.createConfigurationContext(
            Configuration(baseContext.resources.configuration).apply {
                setLocale(Locale.SIMPLIFIED_CHINESE)
            }
        )

        val partialFailure = RestoreOperationResult(
            success = false,
            failureReason = RestoreFailureReason.NETWORK,
            categories = persistentListOf(
                RestoreCategoryResult(categoryId = "bookshelf", status = RestoreCategoryStatus.RESTORED),
                RestoreCategoryResult(
                    categoryId = "bookSource",
                    status = RestoreCategoryStatus.FAILED,
                    failureReason = RestoreFailureReason.NETWORK,
                ),
            ),
        )

        val englishToast = partialFailure.formatQuickRestoreToast(englishContext)
        assertFalse("English locale must not contain full-width colon: $englishToast", '：' in englishToast)
        assertTrue(englishToast.contains(": "))

        val zhCnToast = partialFailure.formatQuickRestoreToast(zhCnContext)
        assertTrue("zh-CN locale should format reason cleanly: $zhCnToast", zhCnToast.contains("："))

        val totalFailure = RestoreOperationResult(
            success = false,
            failureReason = RestoreFailureReason.WEBDAV_AUTHENTICATION,
        )
        val expectedEnFail = englishContext.getString(
            R.string.restore_fail_reason,
            englishContext.getString(R.string.webdav_restore_reason_auth_failed),
        )
        assertEquals(expectedEnFail, totalFailure.formatQuickRestoreToast(englishContext))

        val successResult = RestoreOperationResult(success = true)
        assertEquals(
            englishContext.getString(R.string.restore_success),
            successResult.formatQuickRestoreToast(englishContext),
        )
    }
}
