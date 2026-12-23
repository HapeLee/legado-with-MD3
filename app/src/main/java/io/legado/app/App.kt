package io.legado.app

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.graphics.scale
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.liuyueyi.quick.transfer.constants.TransType
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.logger.DefaultLogger
import com.script.rhino.ReadOnlyJavaObject
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoWrapFactory
import io.legado.app.constant.AppConst.channelIdBookSourceCheck
import io.legado.app.constant.AppConst.channelIdDownload
import io.legado.app.constant.AppConst.channelIdReadAloud
import io.legado.app.constant.AppConst.channelIdWeb
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.di.appDatabaseModule
import io.legado.app.di.appModule
import io.legado.app.di.mangaEngineModule
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.help.AppFreezeMonitor
import io.legado.app.help.AppWebDav
import io.legado.app.help.CrashHandler
import io.legado.app.help.DefaultData
import io.legado.app.help.DispatchersMonitor
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.RuleBigDataHelp
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.help.config.ThemeConfigStore.applyDayNightInit
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.Cronet
import io.legado.app.help.http.ObsoleteUrlFactory
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.rhino.NativeBaseSource
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.storage.Backup
import io.legado.app.lib.theme.primaryColor
import io.legado.app.model.BookCover
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.FirebaseManager
import io.legado.app.utils.LogUtils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isDebuggable
import io.legado.app.utils.isNightMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.chromium.base.ThreadUtils
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext.startKoin
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.io.File
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.logging.Level

class App : Application(), SingletonImageLoader.Factory {

    private val themeGateway get() = get<ThemeSettingsGateway>()
    private val otherGateway get() = get<OtherSettingsGateway>()
    private val backupGateway get() = get<BackupSettingsGateway>()
    private val readGateway get() = get<ReadSettingsGateway>()

    override fun newImageLoader(context: Context): ImageLoader {
        return get()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 后台朗读可让进程在没有活跃阅读窗口时继续存活。
        get<AppUiConfigurationGateway>().synchronizeSystemDarkTheme(newConfig.isNightMode)
    }

    override fun onCreate() {
        // 首行初始化设置快照层：同步预加载 DataStore（触发 SP 迁移），
        // 之后所有 getPref* 门面读取均为纯内存查找，须先于一切主题/配置读取
        AppConfigStore.init(this)
        // 一次性迁移：把旧版语言偏好写入 AppCompat per-app locales，之后交由
        // autoStoreLocales 持久化。不能每次启动都执行——API 33+ 上会覆盖用户在
        // 系统设置里选择的应用语言，API <33 上此时 AppCompat 存储尚未加载、
        // getApplicationLocales() 恒为空，isEmpty 守卫会形同虚设
        val legacyLanguage = if (!LocalConfig.appLocaleMigrated) {
            LocalConfig.appLocaleMigrated = true
            AppConfigStore.getString(PreferKey.language) ?: "auto"
        } else null
        startKoin {
            androidContext(this@App)
            modules(appDatabaseModule, appModule, mangaEngineModule)
        }
        @Suppress("DEPRECATION")
        AppConfig.initialize(
            shellGateway = get(),
            themeGateway = get(),
            bookshelfGateway = get(),
            otherGateway = get(),
            backupGateway = get(),
            cacheGateway = get(),
            coverGateway = get(),
            readGateway = get(),
            aloudGateway = get(),
            importBookGateway = get(),
            exportGateway = get(),
        )
        ReadBookConfig.initialize(
            configStore = get(),
            readSettingsGateway = get(),
        )
        if (legacyLanguage != null) {
            get<AppLocaleGateway>().migrateLegacyLanguage(legacyLanguage)
        }
        applyDayNightInit(this)
        if (getPrefString("app_theme", "0") == "12") {
            if (themeGateway.currentSettings.customMode == "accent")
                setTheme(R.style.ThemeOverlay_WhiteBackground)

            val colorImagePath = getPrefString(PreferKey.colorImage)
            if (!colorImagePath.isNullOrBlank()) {
                val file = File(colorImagePath)
                if (file.exists()) {
                    val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                    if (bitmap != null) {
                        val colorAccuracy = true
                        val targetWidth = if (colorAccuracy) (bitmap.width / 4).coerceAtMost(256) else 16
                        val targetHeight = if (colorAccuracy) (bitmap.height / 4).coerceAtMost(256) else 16
                        val scaledBitmap = bitmap.scale(targetWidth, targetHeight, false)

                        val options = DynamicColorsOptions.Builder()
                            .setContentBasedSource(scaledBitmap)
                            .build()

                        DynamicColors.applyToActivitiesIfAvailable(this, options)
                        bitmap.recycle()
                    }
                }
            }else{
                DynamicColors.applyToActivitiesIfAvailable(
                    this,
                    DynamicColorsOptions.Builder()
                        .setContentBasedSource(this.primaryColor)
                        .build()
                )
            }
        }
        super.onCreate()
        FirebaseManager.init(this)
        CrashHandler(this)
        if (isDebuggable) {
            ThreadUtils.setThreadAssertsDisabledForTesting(true)
        }
        registerActivityLifecycleCallbacks(LifecycleHelp)
        // Rhino 的全局 ContextFactory 必须在任何线程执行 Context.enter() 之前安装：
        // 它只在 RhinoScriptEngine 的 object init 里通过 ContextFactory.initGlobal 生效，
        // 而 Context.enter() 取的就是这个全局工厂。原先 initRhino() 排在下面那个
        // Coroutine.async 的末尾，冷启动早期执行的脚本（书源登录/换源/解析）可能先拿到
        // 普通 Context，强转 RhinoContext 会直接崩溃并把该线程永久污染。
        // 这里改为在 onCreate 中同步执行；RhinoWrapFactory 注册同理要早于任何脚本执行。
        initRhino()
        // 内置默认数据迁移放在 onCreate 同步区发起，早于任何 Activity。
        // 它原先排在下面那个 Coroutine.async 的末尾，与 MainActivity.upVersion()
        // 并发、先后不确定；现在 DefaultData 自己判断是否有待迁移项，不再依赖
        // LocalConfig.versionCode，这里只做只读判断，数据导入仍在内部异步执行。
        DefaultData.upVersion()
        Coroutine.async {
            get<BackupSettingsGateway>().settings
                .map {
                    listOf(it.webDavUrl, it.webDavDir, it.webDavAccount, it.webDavPassword)
                }
                .distinctUntilChanged()
                .collect { AppWebDav.upConfig() }
        }
        // themeMode 是日夜的唯一来源，除外观设置外（阅读页快捷按钮、主题包、恢复备份）
        // 也会直接写网关。AppCompat 的夜间模式统一跟随网关，否则资源配置不变，
        // WebView、旧 View 界面拿到的仍是切换前的深浅色。
        Coroutine.async {
            get<AppShellSettingsGateway>().settings
                .map { it.themeMode }
                .distinctUntilChanged()
                .collect {
                    withContext(Main) { ThemeConfigStore.initNightMode() }
                }
        }
        Coroutine.async {
            LogUtils.init(this@App)
            LogUtils.d("App", "onCreate")
            LogUtils.logDeviceInfo()
            //预下载Cronet so
            Cronet.preDownload()
            createNotificationChannels()
            LiveEventBus.config()
                .lifecycleObserverAlwaysActive(true)
                .autoClear(false)
                .enableLogger(BuildConfig.DEBUG || otherGateway.currentSettings.recordLog)
                .setLogger(EventLogger())
            AppFreezeMonitor.init(this@App)
            DispatchersMonitor.init()
            URL.setURLStreamHandlerFactory(ObsoleteUrlFactory(okHttpClient))
            launch { installGmsTlsProvider(appCtx) }
            //初始化封面
            BookCover.toString()
            //清除过期数据
            appDb.cacheDao.clearDeadline(System.currentTimeMillis())
            if (getPrefBoolean(PreferKey.autoClearExpired, true)) {
                val clearTime = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                appDb.searchBookDao.clearExpired(clearTime)
            }
            RuleBigDataHelp.clearInvalid()
            BookHelp.clearInvalidCache()
            Backup.clearCache()
            get<ReadStyleGateway>().clearUnusedBackgrounds()
            ThemeConfigStore.clearBg()
            launch(Dispatchers.Default) {
                delay(1200L)
                preloadHotUiClasses()
            }
            //初始化简繁转换引擎
            when (readGateway.currentSettings.chineseConverterType) {
                1 -> {
                    ChineseUtils.fixT2sDict()
                    ChineseUtils.preLoad(true, TransType.TRADITIONAL_TO_SIMPLE)
                }

                2 -> ChineseUtils.preLoad(true, TransType.SIMPLE_TO_TRADITIONAL)
            }
            //调整排序序号
            SourceHelp.adjustSortNumber()
            //同步阅读记录
            if (backupGateway.currentSettings.syncBookProgress) {
                AppWebDav.upConfig()
                AppWebDav.downloadAllBookProgress()
            }
        }
    }

    /**
     * 尝试在安装了GMS的设备上(GMS或者MicroG)使用GMS内置的Conscrypt
     * 作为首选JCE提供程序，而使Okhttp在低版本Android上
     * 能够启用TLSv1.3
     * https://f-droid.org/zh_Hans/2020/05/29/android-updates-and-tls-connections.html
     * https://developer.android.google.cn/reference/javax/net/ssl/SSLSocket
     *
     * @param context
     * @return
     */
    private fun installGmsTlsProvider(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return
        }
        try {
            val gmsPackageName = "com.google.android.gms"
            val appInfo = packageManager.getApplicationInfo(gmsPackageName, 0)
            if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0) {
                return
            }
            val gms = context.createPackageContext(
                gmsPackageName,
                CONTEXT_INCLUDE_CODE or CONTEXT_IGNORE_SECURITY
            )
            gms.classLoader
                .loadClass("com.google.android.gms.common.security.ProviderInstallerImpl")
                .getMethod("insertProvider", Context::class.java)
                .invoke(null, gms)
        } catch (e: java.lang.Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 冷启动首帧稳定后在后台线程预加载并触发高频 UI/阅读器类的 ART 字节码校验（VerifyClass），
     * 避免用户首次点开书籍、呼出阅读菜单或切换主屏 Tab 时在主线程同步阻塞 30–50ms。
     * 使用 initialize = false + declaredMethods 仅触发类校验，不执行静态初始化块。
     */
    private fun preloadHotUiClasses() {
        val loader = classLoader ?: return
        val classNames = arrayOf(
            "io.legado.app.ui.book.read.ReadBookViewModel",
            "io.legado.app.ui.book.read.ReadBookController",
            "io.legado.app.ui.book.read.ReadBookUiState",
            "io.legado.app.ui.book.read.ReadBookRouteScreenKt",
            "io.legado.app.ui.book.read.ReadBookMenuBarKt",
            "io.legado.app.ui.book.read.ReadConfigUpdateDelegate",
            "io.legado.app.ui.book.read.SelectionMenuConfigItem",
            "io.legado.app.feature.reader.ReaderCanvasSurfaceKt",
            "io.legado.app.feature.explore.ExploreMainRouteKt",
            "io.legado.app.ui.main.rss.RssRouteScreenKt",
            "io.legado.app.ui.main.my.MyRouteScreenKt",
            "io.legado.app.ui.main.home.HomeRouteScreenKt",
            "androidx.compose.material3.SliderKt",
            "androidx.compose.material3.SliderDefaults",
            "com.materialkolor.dynamiccolor.ColorSpec2021",
            "com.materialkolor.dynamiccolor.ColorSpec2025",
            "com.materialkolor.dynamiccolor.ColorSpec2026",
        )
        for (name in classNames) {
            runCatching {
                Class.forName(name, false, loader).declaredMethods
            }
        }
    }

    /**
     * 创建通知ID
     */
    private fun createNotificationChannels() {
        val downloadChannel = NotificationChannel(
            channelIdDownload,
            getString(R.string.action_download),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val readAloudChannel = NotificationChannel(
            channelIdReadAloud,
            getString(R.string.read_aloud),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val bookSourceCheckChannel = NotificationChannel(
            channelIdBookSourceCheck,
            getString(R.string.check_book_source),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val webChannel = NotificationChannel(
            channelIdWeb,
            getString(R.string.web_service),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        //向notification manager 提交channel
        notificationManager.createNotificationChannels(
            listOf(
                downloadChannel,
                bookSourceCheckChannel,
                readAloudChannel,
                webChannel
            )
        )
    }

    private fun initRhino() {
        @Suppress("UNUSED_EXPRESSION")
        RhinoScriptEngine
        RhinoWrapFactory.register(BookSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(RssSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(HttpTTS::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(ExploreRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(SearchRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookInfoRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(ContentRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookChapter::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(Book.ReadConfig::class.java, ReadOnlyJavaObject.factory)
    }

    class EventLogger : DefaultLogger() {

        override fun log(level: Level, msg: String) {
            super.log(level, msg)
            LogUtils.d(TAG, msg)
        }

        override fun log(level: Level, msg: String, th: Throwable?) {
            super.log(level, msg, th)
            LogUtils.d(TAG, "$msg\n${th?.stackTraceToString()}")
        }

        companion object {
            private const val TAG = "[LiveEventBus]"
        }
    }

    companion object {
        init {
            if (BuildConfig.DEBUG) {
                System.setProperty("kotlinx.coroutines.debug", "on")
            }
        }
    }

}
