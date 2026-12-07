package io.legado.app.ui.widget.components

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.theme.LocalLegadoThemeColors
import io.legado.app.ui.theme.MiuixThemeWrapper
import io.legado.app.ui.theme.ThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import splitties.init.injectAsAppCtx

/**
 * Miuix 引擎没有 VisualTransformation，密码遮挡由 AppTextField 的
 * PasswordMaskOutputTransformation 承担：界面必须遮挡，回调必须拿到明文。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w398dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AppTextFieldPasswordMaskTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun miuixPasswordFieldMasksDisplayedTextAndKeepsPlainValue() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        var latest = ""
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "miuix"))) {
                    val colors = LocalLegadoThemeColors.current.copy(
                        composeEngine = ThemeResolver.resolveComposeEngine("miuix"),
                    )
                    CompositionLocalProvider(LocalLegadoThemeColors provides colors) {
                        MiuixThemeWrapper(colors, null, applyBackground = false) {
                            var value by remember { mutableStateOf("") }
                            AppTextField(
                                value = value,
                                onValueChange = {
                                    value = it
                                    latest = it
                                },
                                label = "Password",
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                            )
                        }
                    }
                }
            }
        }

        compose.onNode(hasSetTextAction()).assertIsDisplayed().performTextInput("abc123")
        compose.waitForIdle()

        assertEquals("abc123", latest)
        // 渲染文本必须是遮挡字符；InputText 语义仍保留明文，与 PasswordVisualTransformation 路径一致，
        // 因为 IME 与输入法需要真实文本。
        compose.onNode(hasSetTextAction()).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("••••••"),
            ),
        )
    }

    @Test
    fun miuixPlainFieldRoundTripsTypedTextAndExternalValue() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        var latest = ""
        val external = mutableStateOf("init")
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "miuix"))) {
                    val colors = LocalLegadoThemeColors.current.copy(
                        composeEngine = ThemeResolver.resolveComposeEngine("miuix"),
                    )
                    CompositionLocalProvider(LocalLegadoThemeColors provides colors) {
                        MiuixThemeWrapper(colors, null, applyBackground = false) {
                            AppTextField(
                                value = external.value,
                                onValueChange = {
                                    external.value = it
                                    latest = it
                                },
                                label = "Title",
                                singleLine = true,
                            )
                        }
                    }
                }
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("hi")
        compose.waitForIdle()
        // 输入回写给调用方，且文本没有因双向同步被回滚
        assertEquals("inithi", latest)
        compose.onNode(hasSetTextAction()).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString("inithi"),
            ),
        )

        // 外部值变化要能回写输入框（切换条目、程序化清空等）
        external.value = ""
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                AnnotatedString(""),
            ),
        )
    }
}
