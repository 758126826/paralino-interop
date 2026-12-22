import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
}

fun loadUserProperties(rootDir: File): Properties? {
    val propsFile = File(rootDir, "user.properties")
    if (!propsFile.exists()) return null
    return Properties().apply { load(FileInputStream(propsFile)) }
}

// This block runs after configuration is complete and tasks are created
tasks.whenTaskAdded {
    val task = this
    // We look for tasks that assemble or bundle our specific variants
    val variantsToCheck = listOf("playStoreRelease", "playStoreReleaseTest", "playStoreDebug")

    // Find if the current task is assembling or bundling one of our target variants
    val targetVariant = variantsToCheck.find { variant ->
        // we capitalize so it can match the task name
        val adjustedName = variant.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        task.name.equals("assemble${adjustedName}", ignoreCase = true) ||
                task.name.equals("bundle${adjustedName}", ignoreCase = true)
    }

    if (targetVariant != null) {
        val taskName = task.name.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase() else it.toString()
        }
        val verifyTaskName = "verifyFcmConfigFor${taskName}"

        if (tasks.findByName(verifyTaskName) == null) {
            val verifyTask = tasks.register(verifyTaskName) {
                doLast {
                    // Dynamically construct the path based on the variant name
                    // e.g., "androidApp/src/playStoreRelease/res/values/fcm_config.xml"
                    val fcmConfigFile = rootProject.file("androidApp/src/$targetVariant/res/values/fcm_config.xml")

                    if (!fcmConfigFile.exists()) {
                        throw FileNotFoundException("Missing Firebase config file for $targetVariant at ${fcmConfigFile.path}")
                    }
                }
            }
            task.dependsOn(verifyTask)
        }
    }
}

// 商店版开关（默认全关，中文直装版不变）：
// -PstoreEnglish=true 英文版首次默认英文；
// -PstorePackage=com.mylove.family 商店全新包名（原包名属原作者、已被商店认领）。
// 两者可同传：./gradlew :androidApp:assembleDirectReleaseLocal -PstoreEnglish=true -PstorePackage=com.mylove.family
val storeEnglishEdition = project.findProperty("storeEnglish")?.toString() == "true"
val storePackageName = project.findProperty("storePackage")?.toString()?.takeIf { it.isNotBlank() }
require(storePackageName == null || Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(storePackageName)) {
    "storePackage must be a valid applicationId, e.g. com.mylove.family"
}

android {
    namespace = "app.paralino.android"
    compileSdk = libs.versions.compileSdk.get().toInt()

    // release config is dynamically injected in release pipeline
    androidComponents.beforeVariants { variant ->
        val names = variant.productFlavors.map { flavor -> flavor.second }
        val variantIgnore = variant.buildType == "releaseTest" && (names.contains("direct") || names.contains("fdroid"))
                || variant.buildType == "releaseLocal" && names.contains("playStore")
        variant.enable = !variantIgnore
    }

    applicationVariants.all {
        outputs.all {
            val name = "MyLove"
            val sep = "_"
            val flavor = productFlavors[0].name.take(3)
            val buildType = buildType.name.take(1).uppercase()
            val versionName = versionName
            val newApkName = "$name$sep" + "v$versionName$buildType.apk"
            (this as BaseVariantOutputImpl).outputFileName = newApkName
        }
    }

    defaultConfig {
        applicationId = storePackageName ?: "app.paralino.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"

        base.archivesName = "MyLove_v$versionName($versionCode)"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val userProps = loadUserProperties(rootProject.rootDir)
        resValue("string", "glitchTipDSN", userProps?.getProperty("glitchTipDSNAndroid") ?: "")

        // room schema export
        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
            }
        }
    }

    // signing configs are dynamically injected in release pipeline
    signingConfigs {
        val userProps = loadUserProperties(rootProject.rootDir)

        apply {
            val storePasswordValue = userProps?.getProperty("testKeyPassword")
            val keyAliasValue = userProps?.getProperty("testKeyAlias")
            val storeFileValue = file("${projectDir.parentFile}/paralinoTestKey")
            if (!storePasswordValue.isNullOrBlank() && !keyAliasValue.isNullOrBlank() && storeFileValue.exists()) {
                create("testConfig") {
                    storePassword = storePasswordValue
                    keyAlias = keyAliasValue
                    keyPassword = storePasswordValue
                    storeFile = storeFileValue
                }
            }
        }

        apply {
            val storePasswordValue = userProps?.getProperty("releaseStorePassword")
            val keyAliasValue = userProps?.getProperty("releaseKeyAlias")
            val keyPasswordValue = userProps?.getProperty("releaseKeyPassword")
            val storeFileValue = file("${projectDir.parentFile}/releaseKeystore.jks")

            if (!storePasswordValue.isNullOrBlank() && !keyAliasValue.isNullOrBlank() && !keyPasswordValue.isNullOrBlank() && storeFileValue.exists()) {
                create("releaseConfig") {
                    storePassword = storePasswordValue
                    keyAlias = keyAliasValue
                    keyPassword = keyPasswordValue
                    storeFile = storeFileValue
                }
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")

            buildConfigField("String", "devServerUrl", "\"\"")
            buildConfigField("String", "devServerKey", "\"\"")
            buildConfigField("String", "devPublicServerUrl", "\"\"")

            buildConfigField("boolean", "internalTesting", "false")
            buildConfigField("boolean", "forceLogToSystem", "false")
            // 免费上架版：-PstoreFree=true 时隐藏个人收款码/付费分档（默认关）
            buildConfigField("boolean", "storeFreeEdition", (project.findProperty("storeFree")?.toString() == "true").toString())
            buildConfigField("boolean", "storeEnglishEdition", storeEnglishEdition.toString())
            buildConfigField("boolean", "fdroidEdition", "false")

            signingConfigs.findByName("releaseConfig")
                ?.takeIf { it.storeFile != null }
                ?.let { config ->
                    this.signingConfig = config
                }
        }
        getByName("debug") {
            isDebuggable = true
//            isMinifyEnabled = true
//            isShrinkResources = true
//            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            versionNameSuffix = "D"
            applicationIdSuffix = ".dev"

            buildConfigField("boolean", "internalTesting", "true")
            buildConfigField("boolean", "forceLogToSystem", "true")
            buildConfigField("boolean", "storeFreeEdition", (project.findProperty("storeFree")?.toString() == "true").toString())
            buildConfigField("boolean", "storeEnglishEdition", storeEnglishEdition.toString())
            buildConfigField("boolean", "fdroidEdition", "false")

            val userProps = loadUserProperties(rootProject.rootDir)
            buildConfigField("String", "devServerUrl", userProps?.getProperty("devServerUrl") ?: "\"\"")
            buildConfigField("String", "devServerKey", userProps?.getProperty("devServerKey") ?: "\"\"")
            buildConfigField("String", "devPublicServerUrl", userProps?.getProperty("devPublicServerUrl") ?: "\"\"")

            signingConfigs.findByName("testConfig")
                ?.takeIf { it.storeFile != null }
                ?.let { config ->
                    this.signingConfig = config
                }
        }
        create("releaseTest") {
            initWith(getByName("release"))
            matchingFallbacks.add("release")
            buildConfigField("boolean", "internalTesting", "true")
            buildConfigField("boolean", "forceLogToSystem", "true")
            isDebuggable = true

            signingConfigs.findByName("testConfig")
                ?.takeIf { it.storeFile != null }
                ?.let { config ->
                    this.signingConfig = config
                }
        }
        create("releaseLocal") {
            initWith(getByName("release"))
            matchingFallbacks.add("release")
            isDefault = true
            (signingConfigs.findByName("testConfig")?.takeIf { it.storeFile != null }
                ?: signingConfigs.findByName("debug")?.takeIf { it.storeFile != null })
                ?.let { config ->
                    this.signingConfig = config
                }
        }
    }

    flavorDimensions += "version"
    productFlavors {
        create("playStore") {
            dimension = "version"
            versionCode = 118
            versionName = "2.7.11"

            val userProps = loadUserProperties(rootProject.rootDir)
            // 上游订阅（RevenueCat）已屏蔽：永不注入原作者密钥。
            buildConfigField("String", "revenueCatApiKey", "null")
            manifestPlaceholders["MAPS_API_KEY"] = userProps?.getProperty("MAPS_API_KEY").orEmpty()
        }
        create("direct") {
            dimension = "version"
            versionCode = 118
            versionName = "2.7.11"
            isDefault = true

            buildConfigField("String", "revenueCatApiKey", "null")

            // MapLibre Compose (0.15+) ships only 64-bit libs, and direct release has no Google Maps fallback.
            // Which means there are no maps at all for 32-bit direct release, and we can only target 64-bit here
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        // F-Droid 免费精简版：全免费（storeFree）、默认英文、无 ML Kit 闭源
        // OCR（src/fdroid 占位整屏屏蔽）、无个人收款码资源（paywallRes 不进
        // 本 flavor）、无 GMS/Firebase/RevenueCat（与 direct 同为去谷歌）。
        // 收费版 direct/playStore 默认行为不变。
        create("fdroid") {
            dimension = "version"
            applicationId = "com.mylove.family"
            versionCode = 118
            versionName = "2.7.11"

            buildConfigField("String", "revenueCatApiKey", "null")
            buildConfigField("boolean", "storeFreeEdition", "true")
            buildConfigField("boolean", "storeEnglishEdition", "true")
            buildConfigField("boolean", "fdroidEdition", "true")

            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    // ML Kit 实现与个人收款码只进 direct/playStore；fdroid 用占位实现且无收款码。
    // AGP9/Kotlin 需 java+kotlin 双写 srcDirs，单写 java.srcDir 不进 Kotlin 编译。
    sourceSets {
        getByName("direct") {
            java.srcDirs("src/direct/java", "src/mlkit/java")
            kotlin.srcDirs("src/direct/java", "src/mlkit/java")
            res.srcDirs("src/direct/res", "src/paywallRes/res")
        }
        getByName("playStore") {
            java.srcDirs("src/playStore/java", "src/mlkit/java")
            kotlin.srcDirs("src/playStore/java", "src/mlkit/java")
            res.srcDirs("src/playStore/res", "src/paywallRes/res")
        }
        // fdroid 复用 direct 的去谷歌实现（定位/推送/地图占位等），
        // 仅 OCR 占位与清单不同；不含 mlkit/paywallRes。
        getByName("fdroid") {
            java.srcDirs("src/fdroid/java", "src/direct/java")
            kotlin.srcDirs("src/fdroid/java", "src/direct/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        compose = true
        buildConfig = true
    }
    // required for AGP 9.5+ Compose Preview
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // from coroutines
        resources.excludes += "DebugProbesKt.bin"
    }
    androidResources {
        generateLocaleConfig = true
        localeFilters.addAll(
            listOf(
                "en",  // base/English
                "bs",  // Bosnian
                "ca",  // Catalan
                "cs",  // Czech
                "da",  // Danish
                "de",  // German
                "el",  // Greek
                "es",  // Spanish
                "fi",  // Finnish
                "fr",  // French
                "hr",  // Croatian
                "hu",  // Hungarian
                "it",  // Italian
                "nb",  // Norwegian Bokmål
                "nl",  // Dutch
                "pl",  // Polish
                "pt",  // Portuguese (Brazil, pt-BR tag; resources in values-pt)
                "ro",  // Romanian
                "ru",  // Russian
                "sk",  // Slovak
                "sl",  // Slovenian
                "sr",  // Serbian (Cyrillic)
                "sv",  // Swedish
                "tr",  // Turkish
                "uk",  // Ukrainian
                "zh"   // Chinese (Simplified, default language)
            )
        )
    }
}

val directImplementation by configurations
val playStoreImplementation by configurations
val fdroidImplementation by configurations
dependencies {
    implementation(project(path = ":shared"))
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.espresso.core)

    // region android and kotlin
    implementation(libs.kotlin.stdlib)
    // per-app 语言 AppCompatDelegate.setApplicationLocales（原仅传递依赖，显式声明）
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.legacy.support.core.utils)

    implementation(libs.work.runtime.ktx)
    implementation(libs.lifecycle.common.java8)
    implementation(libs.lifecycle.extensions)
    implementation(libs.lifecycle.runtime.ktx)
    // endregion

    // region compose
    implementation(libs.constraintlayout.compose)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.lifecycle.viewmodel.navigation3)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling)
    implementation(libs.compose.ui.tooling.preview)

    implementation(libs.accompanist.permissions)
    // endregion

    // region di
    implementation(project.dependencies.platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    // endregion

    // region utils
    playStoreImplementation(libs.play.services.location)
    playStoreImplementation(libs.firebase.messaging.ktx)
    playStoreImplementation(libs.play.review)

    playStoreImplementation(libs.revenuecat.android)

    playStoreImplementation(libs.maps.google.compose)
    playStoreImplementation(libs.maps.google.compose.utils)
    implementation(libs.maps.maplibre.compose)
    runtimeOnly(libs.maps.maplibre.android.opengl)

    directImplementation(libs.unifiedPush.connector)
    fdroidImplementation(libs.unifiedPush.connector)

    implementation(libs.nanoid)
    implementation(libs.sentry.android)

    implementation(project(path = ":parasodium"))
    implementation(project(path = ":appwrite-android"))

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)
    debugImplementation(libs.logging.interceptor)

    implementation(libs.network.ktor.client.core)
    implementation(libs.network.ktor.client.logging)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)

    // 互通：WebRTC 实时屏幕/摄像头/麦克风 + DataChannel（DTLS-SRTP 默认加密）。
    // 体积大、多 ABI .so：direct 已限 arm64-v8a/x86_64；playStore 靠 AAB 分包。
    implementation(libs.webrtc.android)
    // 内置录制（修复轮5）：短视频拍摄改 CameraX（预览/录制/翻转），
    // 不再依赖系统相机 Intent（三星上点圆钮无反应）。Apache-2.0，
    // 全 flavor（含 fdroid）可用；CAMERA/RECORD_AUDIO 清单已有。
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.video)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)
    // 互通：敏感内容屏蔽 OCR（捆绑中文模型，约数 MB/ABI，离线、无 GMS 依赖）。
    // ML Kit 闭源：只进 direct/playStore，fdroid 免费版不引入（占位整屏屏蔽）。
    directImplementation(libs.mlkit.text.recognition.chinese)
    playStoreImplementation(libs.mlkit.text.recognition.chinese)
    // endregion
}

// used by UnifiedPush
configurations.all {
    val tink = "com.google.crypto.tink:tink-android:1.20.0"
    // You can also use the library declaration catalog
    // val tink = libs.google.tink
    resolutionStrategy {
        force(tink)
        dependencySubstitution {
            substitute(module("com.google.crypto.tink:tink")).using(module(tink))
        }
    }
}