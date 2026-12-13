package io.legado.app.model

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import androidx.core.graphics.drawable.toDrawable
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.request.target.Target.SIZE_ORIGINAL
import io.legado.app.R
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.CoverSettingsGateway
import io.legado.app.domain.gateway.MangaSettingsGateway
import io.legado.app.help.CacheManager
import io.legado.app.help.DefaultData
import io.legado.app.help.glide.BlurTransformation
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.domain.usecase.CoverAlbumUseCase
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isNightMode
import io.legado.app.utils.sysConfiguration
import kotlinx.coroutines.currentCoroutineContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import splitties.init.appCtx
import java.io.File
import kotlin.random.Random

@Keep
object BookCover : KoinComponent {

    private const val coverRuleConfigKey = "legadoCoverRuleConfig"
    const val configFileName = "coverRule.json"
    private val coverAlbumUseCase: CoverAlbumUseCase by inject()
    private val shellSettingsGateway: AppShellSettingsGateway by inject()
    private val coverSettingsGateway: CoverSettingsGateway by inject()
    private val mangaSettingsGateway: MangaSettingsGateway by inject()

    private val isNightTheme: Boolean
        get() = when (shellSettingsGateway.currentSettings.themeMode) {
            "1" -> false
            "2" -> true
            else -> sysConfiguration.isNightMode
        }

    val defaultDrawable: Drawable
        @SuppressLint("UseCompatLoadingForDrawables")
        get() {
            val paths = coverAlbumUseCase.selectedImagePaths(isNightTheme)

            if (paths.isEmpty()) {
                return appCtx.resources.getDrawable(R.drawable.image_cover_default, null)
            }

            val randomPath = paths[Random.nextInt(paths.size)]
            return kotlin.runCatching {
                BitmapUtils.decodeBitmap(randomPath, 600, 900)!!.toDrawable(appCtx.resources)
            }.getOrDefault(appCtx.resources.getDrawable(R.drawable.image_cover_default, null))
        }

    fun getRandomDefaultPath(
        seed: Any? = null,
        isNight: Boolean = isNightTheme
    ): String? {
        val paths = coverAlbumUseCase.selectedImagePaths(isNight)
        if (paths.isEmpty()) return null
        val random = if (seed != null) Random(seed.hashCode()) else Random
        return paths[random.nextInt(paths.size)]
    }

    // 缓存随机封面 Drawable，避免重复解码
    private val randomDrawableCache = mutableMapOf<String, Drawable>()

    fun getRandomDefaultDrawable(
        seed: Any? = null,
        isNight: Boolean = isNightTheme
    ): Drawable {
        val randomPath = getRandomDefaultPath(seed, isNight)
            ?: return appCtx.resources.getDrawable(R.drawable.image_cover_default, null)

        // 生成缓存键
        val cacheKey = "$randomPath-${isNight}"

        // 从缓存中获取，如果没有则解码并缓存
        val drawable = randomDrawableCache.getOrPut(cacheKey) {
            kotlin.runCatching {
                BitmapUtils.decodeBitmap(randomPath, 600, 900)!!.toDrawable(appCtx.resources)
            }.getOrDefault(appCtx.resources.getDrawable(R.drawable.image_cover_default, null))
        }

        // 返回克隆的实例并 mutate，防止多个 View 共享状态（如 bounds）导致显示异常
        return drawable.constantState?.newDrawable()?.mutate() ?: drawable
    }

    /**
     * 加载封面
     */
    fun load(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        onLoadFinish: (() -> Unit)? = null,
    ): RequestBuilder<Drawable> {
        val currentDefault = getRandomDefaultDrawable()
        if (coverSettingsGateway.currentSettings.useDefaultCover) {
            return ImageLoader.load(context, currentDefault)
                .centerCrop()
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        var builder = ImageLoader.load(context, path)
            .apply(options)
        if (onLoadFinish != null) {
            builder = builder.addListener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Drawable?>,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable?>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }
            })
        }
        return builder.placeholder(currentDefault)
            .error(currentDefault)
            .centerCrop()
    }



    /**
     * 加载漫画图片
     */
    fun loadManga(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        transformation: Transformation<Bitmap>? = null,
    ): RequestBuilder<Drawable> {
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
            .set(OkHttpModelLoader.mangaOption, true)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        var builder = ImageLoader.load(context, path)
            .apply(options)
            .override(context.resources.displayMetrics.widthPixels, SIZE_ORIGINAL)
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .skipMemoryCache(true)
        if (transformation != null) {
            builder = builder.transform(transformation)
        }
        builder = if (mangaSettingsGateway.currentSettings.disableMangaCrossFade) {
            builder
        } else {
            builder.transition(DrawableTransitionOptions.withCrossFade())
        }

        return builder
    }


    fun preloadManga(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
    ): RequestBuilder<File?> {
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
            .set(OkHttpModelLoader.mangaOption, true)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        return Glide.with(context)
            .downloadOnly()
            .apply(options)
            .load(path)
    }

    /**
     * 加载模糊封面
     */
    fun loadBlur(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
    ): RequestBuilder<Drawable> {
        val currentDefault = getRandomDefaultDrawable()
        val loadBlur = ImageLoader.load(context, currentDefault)
            .transform(BlurTransformation(25), CenterCrop())
        if (coverSettingsGateway.currentSettings.useDefaultCover) {
            return loadBlur
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        return ImageLoader.load(context, path)
            .apply(options)
            .transform(BlurTransformation(25), CenterCrop())
            .transition(DrawableTransitionOptions.withCrossFade(1500))
            .thumbnail(loadBlur)
    }

    fun getCoverRule(): CoverRule {
        return getConfig() ?: DefaultData.coverRule
    }

    fun getConfig(): CoverRule? {
        val rule = GSON.fromJsonObject<CoverRule>(CacheManager.get(coverRuleConfigKey))
            .getOrNull() ?: return null
        val searchUrl: String? = rule.searchUrl
        val coverRule: String? = rule.coverRule
        return if (searchUrl != null && coverRule != null) rule else null
    }

    suspend fun searchCover(book: Book): String? {
        val config = getCoverRule()
        if (!config.enable || config.searchUrl.isBlank() || config.coverRule.isBlank()) {
            return null
        }
        val analyzeUrl = AnalyzeUrl(
            config.searchUrl,
            book.name,
            source = config,
            coroutineContext = currentCoroutineContext(),
            hasLoginHeader = false
        )
        val res = analyzeUrl.getStrResponseAwait()
        val analyzeRule = AnalyzeRule(book)
        analyzeRule.setCoroutineContext(currentCoroutineContext())
        analyzeRule.setContent(res.body)
        analyzeRule.setRedirectUrl(res.url)
        return analyzeRule.getString(config.coverRule, isUrl = true)
    }

    fun saveCoverRule(config: CoverRule) {
        val json = GSON.toJson(config)
        saveCoverRule(json)
    }

    /**
     * 校验封面规则 JSON 结构：空对象 `{}` 返回 `false`（表示清空规则），
     * 非空对象必须具备字符串 `searchUrl` 与 `coverRule` 字段且合法时返回 `true`。
     */
    internal fun validateCoverRuleJson(json: String): Boolean {
        val parsed = com.google.gson.JsonParser.parseString(json)
        require(parsed.isJsonObject) { "封面规则格式无效" }
        val obj = parsed.asJsonObject
        if (obj.entrySet().isEmpty()) {
            return false
        }
        val searchUrl = obj.get("searchUrl")
        val coverRule = obj.get("coverRule")
        require(
            searchUrl != null && searchUrl.isJsonPrimitive && searchUrl.asJsonPrimitive.isString &&
                coverRule != null && coverRule.isJsonPrimitive && coverRule.asJsonPrimitive.isString
        ) {
            "封面规则缺少必要的 searchUrl 或 coverRule 字段"
        }
        return true
    }

    fun saveCoverRule(json: String) {
        if (!validateCoverRuleJson(json)) {
            delCoverRule()
            return
        }
        CacheManager.put(coverRuleConfigKey, json)
    }

    fun delCoverRule() {
        CacheManager.delete(coverRuleConfigKey)
    }

    @Keep
    data class CoverRule(
        var enable: Boolean = true,
        var searchUrl: String,
        var coverRule: String,
        override var concurrentRate: String? = null,
        override var loginUrl: String? = null,
        override var loginUi: String? = null,
        override var header: String? = null,
        override var jsLib: String? = null,
        override var enabledCookieJar: Boolean? = false,
    ) : BaseSource {

        override fun getTag(): String {
            return searchUrl
        }

        override fun getKey(): String {
            return searchUrl
        }
    }

}
