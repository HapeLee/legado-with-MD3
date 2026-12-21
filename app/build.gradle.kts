import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.application)
    alias(libs.plugins.aboutlibraries.android)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.room)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.baselineprofile)
}

apply(from = "download.gradle")
apply(from = "mochi-compat.gradle")

aboutLibraries {
    collect {
        configPath = file("aboutlibraries")
    }
}


val versionPropsFile = file("version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) {
        load(FileInputStream(versionPropsFile))
    }
}

val versionMajor = versionProps["VERSION_MAJOR"]?.toString()?.toInt() ?: 0
val versionMinor = versionProps["VERSION_MINOR"]?.toString()?.toInt() ?: 0
val versionPatch = versionProps["VERSION_PATCH"]?.toString()?.toInt() ?: 0
val appName = "legado"
val projectVersionName = "$versionMajor.$versionMinor.$versionPatch"
val enableAbiSplits = providers.gradleProperty("enableAbiSplits")
    .map(String::toBoolean)
    .getOrElse(true)

// 本地安装过前端依赖时从源码构建，未安装时保留纯 Android 构建方式。
// GitHub Actions 已在打包前独立构建并同步前端，避免在这里重复构建。
val webDir = rootProject.file("modules/web")
val pnpmExecutable = if (System.getProperty("os.name").startsWith("Windows")) "pnpm.cmd" else "pnpm"
val buildLocalWeb = providers.gradleProperty("buildWeb").map(String::toBoolean)
    .getOrElse(!providers.environmentVariable("GITHUB_ACTIONS").isPresent &&
        webDir.resolve("node_modules/vite/package.json").isFile &&
        providers.environmentVariable("PATH").orNull.orEmpty().split(File.pathSeparator)
            .any { File(it, pnpmExecutable).isFile })
val localAssets = layout.buildDirectory.dir("generated/localWebAssets")
if (buildLocalWeb) {
    val buildWeb = tasks.register<Exec>("buildLocalWeb") {
        workingDir(webDir)
        commandLine(pnpmExecutable, "build")
        // 内置前端跟随应用服务地址，不携带开发机的配置，也不触发 CI 的源码资源同步。
        environment("VITE_API", "")
        environment("GITHUB_ENV", "")
        inputs.files(fileTree(webDir) {
            exclude("node_modules/**", "dist/**", "coverage/**", "*.tsbuildinfo")
        })
        outputs.dir(webDir.resolve("dist"))
    }
    val prepareAssets = tasks.register<Sync>("prepareLocalWebAssets") {
        dependsOn(buildWeb)
        from("src/main/assets") { exclude("web/vue/**") }
        from(webDir.resolve("dist")) { into("web/vue") }
        into(localAssets)
    }
    tasks.named("preBuild") { dependsOn(prepareAssets) }
}

android {
    // Compose 1.13.0-beta01 要求 compileSdk >= 37.1；Miuix 0.9.5-beta01 的 AAR 元数据进一步要求 37.2
    // （android-37.0/37.1 会被 checkAarMetadata 拒绝）。
    compileSdk = 37
    compileSdkMinor = 2
    namespace = "io.legado.app"

    signingConfigs {
        if (project.hasProperty("RELEASE_STORE_FILE")) {
            create("myConfig") {
                storeFile = file(project.property("RELEASE_STORE_FILE") as String)
                storePassword = project.property("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.property("RELEASE_KEY_ALIAS") as String
                keyPassword = project.property("RELEASE_KEY_PASSWORD") as String
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    defaultConfig {
        applicationId = "io.legato.kazusa"
        minSdk = 26
        targetSdk = 37
        versionCode = System.getenv("COMMIT_NUMBER")?.toInt()?.let { 10000 + it } ?: 32640
        versionName = System.getenv("APP_VERSION_NAME") ?: projectVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "Cronet_Version", "\"${project.findProperty("CronetVersion")}\"")
        buildConfigField(
            "String",
            "Cronet_Main_Version",
            "\"${project.findProperty("CronetMainVersion")}\""
        )

        javaCompileOptions {
            annotationProcessorOptions {
                arguments += mapOf(
                    "room.incremental" to "true",
                    "room.expandProjection" to "true",
                    "room.schemaLocation" to "$projectDir/schemas"
                )
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        getByName("release") {
            if (project.hasProperty("RELEASE_STORE_FILE")) {
                signingConfig = signingConfigs.getByName("myConfig")
            }
            manifestPlaceholders["app_name"] = "@string/app_name"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
                "cronet-proguard-rules.pro"
            )
        }
        create("noR8") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-noR8"
        }
        getByName("debug") {
            applicationIdSuffix = ".debug"
            if (project.hasProperty("RELEASE_STORE_FILE")) {
                signingConfig = signingConfigs.getByName("myConfig")
            }
            manifestPlaceholders["app_name"] = "@string/app_name"
            versionNameSuffix = "_debug"
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
                "cronet-proguard-rules.pro"
            )
        }
    }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    // 维度顺序决定变体名：appCoreDebug / appComicDebug。
    flavorDimensions += listOf("mode", "engine")
    productFlavors {
        create("app") {
            dimension = "mode"
            manifestPlaceholders["APP_CHANNEL_VALUE"] = "app"
        }
        // 基础产品：不含本地推理运行时与内置模型；云端 OCR、AI 识图/翻译保持可用。
        create("core") {
            dimension = "engine"
            buildConfigField("boolean", "MANGA_LOCAL_ENGINE", "false")
        }
        // 漫画增强版：内置 ML Kit、ONNX Runtime、气泡模型和本地引擎装配。
        // 产品标记与变体名统一用 comic，不再叫 full——它相对 core 多的就是漫画本地翻译能力。
        create("comic") {
            dimension = "engine"
            buildConfigField("boolean", "MANGA_LOCAL_ENGINE", "true")
            proguardFile("proguard-manga-engine.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources.excludes.add("META-INF/*")
    }

    sourceSets {
        if (buildLocalWeb) {
            getByName("main").assets.directories.apply {
                clear()
                add(localAssets.get().asFile.absolutePath)
            }
        }
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }

    lint {
        baseline = file("lint-baseline.xml")
        checkDependencies = true
        // UnusedResources 在基线里占 1223/1621 条、12218 行（全文件的 75%），几乎全是
        // 跟随上游时留下的资源；release 本来就开了精确资源压缩，它们不会进 APK。
        // 关掉它让基线只剩真正值得盯的那部分，新增问题照样报红。
        disable += "UnusedResources"
    }

    testOptions {
        unitTests {
            // 阅读器核心在构造期就读字符串资源（TextPageFactory 的 keepSwipeTip、
            // TextPage 的默认 text/title、ReadView 的无障碍动作名）。不打开这个，
            // Robolectric 下取任何 R.string 都是 Resources$NotFoundException，
            // 整条阅读器测试线（Track D·D1c）就起不来。
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

ksp {
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
    arg("room.generateKotlin", "false")
}

dependencies {
    implementation(libs.androidx.profileinstaller)
    "baselineProfile"(project(":baselineprofile"))
    coreLibraryDesugaring(libs.desugar)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.bundles.androidTest)
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.bundles.coroutines)
    implementation(libs.core.ktx)
    implementation(libs.appcompat.appcompat)
    implementation(libs.activity.ktx)
    implementation(libs.fragment.ktx)
    implementation(libs.preference.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.webkit)
    implementation(libs.material)
    implementation(libs.flexbox)
    implementation(libs.gson)
    implementation(libs.lifecycle.common.java8)
    implementation(libs.lifecycle.service)
    implementation(libs.media.media)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.splitties.appctx)
    implementation(libs.splitties.systemservices)
    implementation(libs.splitties.views)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    androidTestImplementation(libs.room.testing)
    implementation(libs.liveeventbus)
    implementation(libs.jsoup)
    implementation(libs.json.path)
    implementation(libs.jsoupxpath)
    implementation(libs.intellij.markdown)
    implementation(project(":modules:book"))
    implementation(project(":modules:rhino"))
    implementation(libs.okhttp)
    implementation(fileTree(mapOf("dir" to "cronetlib", "include" to listOf("*.jar", "*.aar"))))
    implementation(libs.protobuf.javalite)
    implementation(libs.glide.glide)
    implementation(libs.glide.okhttp)
    ksp(libs.glide.ksp)
    implementation(libs.androidsvg)
    implementation(libs.glide.svg)
    implementation(libs.glide.recyclerview)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.gson)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.server.websockets)
    implementation(libs.zxing.lite)
    implementation(libs.colorpicker)
    implementation(libs.colorpicker.compose)
    implementation(libs.libarchive)
    implementation(libs.commons.text)
    implementation(libs.markwon.core)
    implementation(libs.markwon.image.glide)
    implementation(libs.markwon.ext.tables)
    implementation(libs.markwon.html)
    implementation(libs.quick.chinese.transfer.core)
    // 书源 JS 通过 Packages.cn.hutool.* 调用，保留在 classpath（应用代码不依赖，见 AGENTS.md）
    implementation(libs.hutool.crypto)
    //noinspection GradleDependency
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.perf)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.startup.runtime)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.androidx.compose.ui)
    // Compose 整条线对齐（版本见 gradle/libs.versions.toml 的 composeTrain）：
    // platform(compose-bom) 不具强制力，material3 的传递依赖会把整线抬到缺少
    // b/549552303 修复的 alpha 版本，因此这些构件需要显式声明版本。
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui.text)
    implementation(libs.androidx.compose.ui.util)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.material.ripple)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.material3)
    implementation(libs.aboutlibraries.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.coil.network.okhttp)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.accompanist.webview)
    implementation(libs.kotlinx.coroutines.android)
    // Bundled recognizers work without Google Play Services or first-use downloads.
    // 仅 comic（漫画增强版）内置；core 用 UnavailableMangaLocalEngine 装配，依赖图里不得出现这些库。
    "comicImplementation"(libs.onnxruntime.android)
    "comicImplementation"("com.google.mlkit:text-recognition:${libs.versions.mlkitText.get()}")
    "comicImplementation"("com.google.mlkit:text-recognition-japanese:${libs.versions.mlkitText.get()}")
    "comicImplementation"("com.google.mlkit:text-recognition-chinese:${libs.versions.mlkitText.get()}")
    "comicImplementation"("com.google.mlkit:text-recognition-korean:${libs.versions.mlkitText.get()}")
    implementation(libs.kotlinx.datetime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.constraintlayout.compose)
    implementation(libs.androidx.compose.ui.viewbinding)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    // 显式保持 navigationevent 1.2 系列，保留已分离输入的预测式返回崩溃修复。
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.navigationevent.compose)
    implementation(libs.androidx.compose.adaptive)
    implementation(libs.androidx.compose.adaptive.layout)
    implementation(libs.androidx.compose.adaptive.navigation)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material)
    implementation(libs.compose.materialIcons)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.reorderable)
    implementation(libs.material.kolor)
    implementation(libs.haze.core)
    implementation(libs.haze.blur)
    implementation(libs.miuix.ui)
    implementation(platform(libs.oxygenx.bom))
    implementation(libs.oxygenx.ui)
    implementation(libs.oxygenx.icons.material)
    implementation(libs.oxygenx.material3)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.core)
    implementation(libs.capsule)
    implementation(libs.backdrop)
    implementation(libs.mochi.compose)
    implementation(libs.mochi.ios)
    implementation(libs.coui.material3)
    implementation(libs.coui.icons)
    implementation(libs.lyricViewx)
    implementation(libs.timber)
}

// 每个测试类独占一个 JVM，并且不并行 fork。Robolectric + Compose 动画这一批用例靠推进主线程
// shadow looper 判定长按阈值与预测式返回的时序：前一个类留下的调度队列会让后一个类推不到阈值；
// 多个 fork 并发抢 CPU 时，动画协程赶不上断言（`progress` 停在起始值、`running=false`），
// 同一套代码会在不同批次的类上随机报错。隔离与串行是这类用例成立的前提。
//
// Robolectric 不用 Gradle 的仓库配置：它自己的 MavenArtifactFetcher 直接去 repo1.maven.org 取
// `android-all-instrumented`（每个 SDK 一份，几十 MB），也没有重试。GitHub runner 的出口 IP 被
// Central 限流（HTTP 429）时，整套 Robolectric 用例会以 `Failed to fetch maven artifact` 失败，
// 与编译无关（2026-12-08 的 Verify 就是这样红的）。默认改走 Google 的 Maven Central 镜像，
// 产物坐标一致、本地 ~/.m2 已缓存时不触网；需要换源时用 -ProbolectricRepoUrl / -ProbolectricRepoId 覆盖。
val robolectricRepoUrl = providers.gradleProperty("probolectricRepoUrl").orNull
    ?: "https://maven-central.storage-download.googleapis.com/maven2"
val robolectricRepoId = providers.gradleProperty("probolectricRepoId").orNull ?: "central"

tasks.withType<Test>().configureEach {
    forkEvery = 1
    maxParallelForks = 1
    systemProperty("robolectric.dependency.repo.url", robolectricRepoUrl)
    systemProperty("robolectric.dependency.repo.id", robolectricRepoId)
}
