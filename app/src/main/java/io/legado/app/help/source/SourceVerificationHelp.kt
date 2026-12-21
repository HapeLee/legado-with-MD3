package io.legado.app.help.source

import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.IntentData
import io.legado.app.ui.association.VerificationCodeActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.isMainThread
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.util.concurrent.locks.LockSupport
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes

/**
 * 批量书源校验的协程标记：校验是无人值守的后台任务，不能弹出浏览器/验证码等待用户输入。
 * 走 [BookSourceCheckRepository] 的协程会带上它，JS 的验证入口据此快速失败而不是永久阻塞。
 */
internal object SourceCheckMode : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<SourceCheckMode>
}

/**
 * 源验证
 */
object SourceVerificationHelp {

    private val waitTime = 1.minutes.inWholeNanoseconds

    private val otherSettingsGateway by lazy {
        GlobalContext.get().get<OtherSettingsGateway>()
    }

    private val isBrowserBlocked: Boolean
        get() = otherSettingsGateway.currentSettings.blockSourceBrowser

    private fun notifyBrowserBlocked(source: BaseSource) {
        AppLog.putDebug("已阻止书源「${source.getTag()}」打开内置浏览器")
        appCtx.toastOnUi(R.string.block_source_browser_error)
    }

    private fun getVerificationResultKey(source: BaseSource) =
        getVerificationResultKey(source.getKey())

    private fun getVerificationResultKey(sourceKey: String) = "${sourceKey}_verificationResult"

    /**
     * 获取书源验证结果
     * 图片验证码 防爬 滑动验证码 点击字符 等等
     */
    @Synchronized
    fun getVerificationResult(
        source: BaseSource?,
        url: String,
        title: String,
        useBrowser: Boolean,
        refetchAfterSuccess: Boolean = true,
        html: String? = null
    ): Pair<String, String> {
        source
            ?: throw NoStackTraceException("getVerificationResult parameter source cannot be null")
        require(url.length < 64 * 1024) { "getVerificationResult parameter url too long" }
        check(!isMainThread) { "getVerificationResult must be called on a background thread" }
        if (useBrowser && isBrowserBlocked) {
            notifyBrowserBlocked(source)
            throw NoStackTraceException(appCtx.getString(R.string.block_source_browser_error))
        }

        clearResult(source.getKey())

        if (!useBrowser) {
            appCtx.startActivity<VerificationCodeActivity> {
                putExtra("imageUrl", url)
                putExtra("sourceOrigin", source.getKey())
                putExtra("sourceName", source.getTag())
                putExtra("sourceType", source.getSourceType())
                IntentData.put(getVerificationResultKey(source), Thread.currentThread())
            }
        } else {
            startBrowser(source, url, title, true, refetchAfterSuccess, html)
        }

        var waitUserInput = false
        while (getResult(source.getKey()) == null) {
            if (!waitUserInput && html == null) {
                AppLog.putDebug("等待返回验证结果...")
                waitUserInput = true
            }
            LockSupport.parkNanos(this, waitTime)
        }
        val result = getResult(source.getKey()) ?: throw NoStackTraceException("验证结果为空")
        clearResult(source.getKey())
        if (result.second.isEmpty()) throw NoStackTraceException("验证结果为空")
        return result
    }

    /**
     * 启动内置浏览器
     * @param saveResult 保存网页源代码到数据库
     */
    fun startBrowser(
        source: BaseSource?,
        url: String,
        title: String,
        saveResult: Boolean? = false,
        refetchAfterSuccess: Boolean? = true,
        html: String? = null
    ) {
        source ?: throw NoStackTraceException("startBrowser parameter source cannot be null")
        require(url.length < 64 * 1024) { "startBrowser parameter url too long" }
        if (isBrowserBlocked) {
            notifyBrowserBlocked(source)
            return
        }
        IntentData.put(getVerificationResultKey(source), Thread.currentThread())
        appCtx.startActivity(
            MainActivity.createWebViewIntent(
                appCtx, title, url, source.getKey(), source.getTag(), source.getSourceType(),
                saveResult == true, refetchAfterSuccess != false, html,
            )
        )
    }


    fun checkResult(sourceKey: String) {
        getResult(sourceKey) ?: setResult(sourceKey, "")
        val thread = IntentData.get<Thread>(getVerificationResultKey(sourceKey))
        LockSupport.unpark(thread)
    }

    fun setResult(sourceKey: String, result: String, url: String = "") {
        CacheManager.putMemory(getVerificationResultKey(sourceKey), (url to result))
    }

    fun getResult(sourceKey: String): Pair<String, String>? {
        val pair = CacheManager.getFromMemory(getVerificationResultKey(sourceKey)) as? Pair<*, *>
            ?: return null
        if (pair.first is String && pair.second is String) {
            return pair.first as String to pair.second as String
        }
        return null
    }

    fun clearResult(sourceKey: String) {
        CacheManager.delete(getVerificationResultKey(sourceKey))
    }
}
