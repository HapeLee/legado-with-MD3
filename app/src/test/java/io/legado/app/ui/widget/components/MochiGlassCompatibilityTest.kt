package io.legado.app.ui.widget.components

import android.app.Application
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.test.filters.SdkSuppress
import com.kyant.backdrop.BackdropEffectScope
import io.legado.app.ui.widget.components.mochi.MochiBackdropCompat
import java.lang.reflect.Proxy
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [31, 35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MochiGlassCompatibilityTest {
    /**
     * mochi 0.4.0 起玻璃引擎改用 Compose 的 `asComposeRenderEffect` + `BackdropEffectScope.setRenderEffect`，
     * 不再调用 backdrop 1.x 的 `effects.RenderEffectKt.effect`（`mochi-compat.gradle` 的 Backdrop 重定向
     * 因此是 0 命中），「发布出来的 AAR 内部走某条 legacyGlass」不再是一条可以断言的路径。
     *
     * 仍然跨版本的是垫片 [MochiBackdropCompat] 本身：mochi 按 backdrop 1.x 编译、宿主跑 2.x，
     * 一旦未来的 pin 又把 `android.graphics.RenderEffect` 交给 1.x 的重载，就只剩它能把参数换回
     * Compose 的 `RenderEffect`。所以这里验证垫片对当前解析到的 backdrop 版本可用：
     * 把系统 `RenderEffect` 写回 scope，而不依赖 mochi 的内部类名与方法名。
     */
    // Robolectric runs the SDKs in @Config. @SdkSuppress documents the API floor for lint.
    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
    fun backdropShimAppliesAndroidRenderEffectToTheBackdropScope() {
        var result: RenderEffect? = null
        val scope = Proxy.newProxyInstance(
            BackdropEffectScope::class.java.classLoader,
            arrayOf(BackdropEffectScope::class.java),
        ) { _, method, arguments ->
            when (method.name) {
                "getRenderEffect" -> result
                "setRenderEffect" -> {
                    result = arguments!![0] as RenderEffect?
                    null
                }
                "getDensity", "getFontScale", "toPx-0680j_4" -> 1f
                else -> error("Unexpected effect-scope access: ${method.name}")
            }
        } as BackdropEffectScope
        MochiBackdropCompat.effect(
            scope,
            android.graphics.RenderEffect.createBlurEffect(1f, 1f, Shader.TileMode.CLAMP),
        )
        assertNotNull(result)
    }
}
