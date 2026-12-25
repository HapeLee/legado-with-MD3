package androidx.navigation3.scene;

import androidx.compose.runtime.ProvidableCompositionLocal;

/**
 * Navigation3 把「当前场景」局部变量声明为 internal，但为了阻止
 * {@code SharedEntryInSceneNavEntryDecorator} 给双栏窗格整页再套一层 sharedElement，
 * 需要在该窗格子树里把当前场景置空。Navigation3 的 internal 在 JVM 上仍是 public，
 * 因此用这个同包辅助类读取，避免反射导致 R8 剥离问题。
 */
public final class NavCurrentSceneAccess {
    private NavCurrentSceneAccess() {
    }

    @SuppressWarnings("unchecked")
    public static ProvidableCompositionLocal<Scene<?>> localCurrentScene() {
        return (ProvidableCompositionLocal<Scene<?>>) (ProvidableCompositionLocal<?>)
                SharedEntryInSceneNavEntryDecoratorKt.getLocalCurrentScene();
    }
}