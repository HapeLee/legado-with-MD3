package io.legado.app.utils

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import io.legado.app.domain.gateway.OtherSettingsGateway
import org.koin.core.context.GlobalContext

object FirebaseManager {

    private val otherSettingsGateway
        get() = GlobalContext.get().get<OtherSettingsGateway>()

    val isEnabled: Boolean
        get() = otherSettingsGateway.currentSettings.firebaseEnable

    fun init(context: Context) {
        applyState(context, isEnabled)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        applyState(context, enabled)
    }

    private fun applyState(context: Context, enabled: Boolean) {
        runCatching {
            if (enabled) {
                val app = FirebaseApp.getApps(context).firstOrNull()
                    ?: FirebaseApp.initializeApp(context)
                    ?: return
                FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(true)
                app
            } else {
                if (FirebaseApp.getApps(context).isNotEmpty()) {
                    FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(false)
                    FirebaseApp.getInstance().delete()
                }
            }
        }
    }
}
