import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

// 微信开放平台 AppID。
// 未配置（留空）时，微信授权自动降级为「沙盒模拟模式」，
// 走完整的本地授权链路但不拉起真实微信客户端，保证本地开发不被 AppID 阻塞。
val wechatAppId: String = (project.findProperty("WECHAT_APP_ID") as String?).orEmpty()

// 阿里云短信服务（v1.0.3 认证正式化）。
// 未配置（留空）时，手机号验证码自动降级为「沙盒模式」（本地生成并明文回显）。
// 全部配置后，PhoneAuthManager 将调用 Dysmsapi SendSms 真实下发验证码。
val aliyunSmsAccessKeyId: String = (project.findProperty("ALIYUN_SMS_ACCESS_KEY_ID") as String?).orEmpty()
val aliyunSmsAccessKeySecret: String = (project.findProperty("ALIYUN_SMS_ACCESS_KEY_SECRET") as String?).orEmpty()
val aliyunSmsSignName: String = (project.findProperty("ALIYUN_SMS_SIGN_NAME") as String?).orEmpty()
val aliyunSmsTemplateCode: String = (project.findProperty("ALIYUN_SMS_TEMPLATE_CODE") as String?).orEmpty()

// 云端账号与增量同步后端地址（默认直连线上 Render 服务，亦可通过 Gradle 属性 CLOUD_BASE_URL 覆盖）
val cloudBaseUrl: String = (project.findProperty("CLOUD_BASE_URL") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "https://readtrace-sync-server.onrender.com"

// 国内首版上架合规开关：置为 false 时隐藏广场公开发布入口，仅保留本地/精选浏览
val publicCommunityEnabled: Boolean =
    (project.findProperty("PUBLIC_COMMUNITY_ENABLED") as String?)?.toBooleanStrictOrNull() ?: true

android {
    namespace = "com.example.readtrace"
    compileSdk = 37

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.example.readtrace"
        minSdk = 31
        targetSdk = 36
        versionCode = 56
        versionName = "1.0.20"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "WECHAT_APP_ID", "\"$wechatAppId\"")
        buildConfigField("String", "CLOUD_BASE_URL", "\"$cloudBaseUrl\"")
        buildConfigField("String", "ALIYUN_SMS_ACCESS_KEY_ID", "\"$aliyunSmsAccessKeyId\"")
        buildConfigField("String", "ALIYUN_SMS_ACCESS_KEY_SECRET", "\"$aliyunSmsAccessKeySecret\"")
        buildConfigField("String", "ALIYUN_SMS_SIGN_NAME", "\"$aliyunSmsSignName\"")
        buildConfigField("String", "ALIYUN_SMS_TEMPLATE_CODE", "\"$aliyunSmsTemplateCode\"")
        buildConfigField("boolean", "PUBLIC_COMMUNITY_ENABLED", publicCommunityEnabled.toString())
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file("readtrace-release.jks")
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
            // 无正式签名配置时不再回退 debug key（T1.1）：
            // 正式包必须使用可验证来源的签名，拦截逻辑见下方 taskGraph 检查，
            // 放在执行期而非配置期，避免影响纯 debug 构建（如 CI 仅构建 debug 包）。
        }
    }

    buildTypes {
        debug {
            // 与 release 共用正式签名，避免调试装机与正式包互相覆盖时签名冲突；
            // 本地无 keystore.properties（如 CI）时回退默认调试签名。
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            // P40 安装包瘦身：开启 R8 代码混淆与资源收缩（规则见 proguard-rules.pro）
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests {
            // T3.2：Robolectric 沙盒需要清单元数据来构造应用环境
            isIncludeAndroidResources = true
            all { test ->
                // AGP 9 内置 Kotlin (built_in_kotlinc) 的单测运行时 classpath 缺失测试类输出，
                // 导致 ClassNotFoundException；将测试类目录打成 jar 显式挂载（本地 JVM 单测专用，不影响 APK 构建）
                test.dependsOn(unitTestKotlinClassesJar)
                test.classpath += files(unitTestKotlinClassesJar.flatMap { it.archiveFile })
                // Robolectric 首次运行会把 android-all 运行时（约 130MB）下载进 Maven 本地仓库，
                // 默认落 C 盘 ~/.m2/repository；通过 maven.repo.local（MavenDependencyResolver 最高优先级）
                // 重定向到本仓库 build 目录（已被 .gitignore 忽略，D 盘不受空间保护规则约束）
                test.systemProperty(
                    "maven.repo.local",
                    rootProject.layout.buildDirectory.dir("robolectric-maven-repo").get().asFile.absolutePath,
                )
            }
        }
    }

    lint {
        // T3.1：存量告警一次性登记为 baseline 豁免（由 updateLintBaseline 生成），
        // 之后 CI 的 lintDebug 只对新增告警把关，避免历史债务堵死流水线。
        baseline = file("lint-baseline.xml")

        // T4.9：UnusedResources 曾被整批写进 baseline 永久豁免（112 条），导致「僵尸资源」
        // 这类真实维护债不会被任何门禁发现——功能已删干净，字符串与布局却留在仓库里，
        // 且四个手工维护的文字面（strings / ChangelogData / README / preset_all.json）
        // 与代码之间零约束，删完必然复发。现将该项从豁免中摘出并提升为 error：
        // 它不再是「历史债务」，而是必须当场拦下的新增问题。
        // ⚠️ 如需重建 baseline，不要跑 updateLintBaseline——那会把 T3.1 之后新积累的
        // 存量告警一并豁免，等于把刚摘出来的洞重新堵上。
        error += "UnusedResources"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // V1 每日节律：后台周期刷新内容仓库（WorkManager 为 Jetpack 官方库，dex 占用小）
    implementation(libs.androidx.work.runtime.ktx)
    testImplementation(libs.junit)
    // 单元测试使用 JVM 版 org.json 实现（Android SDK 中的 org.json 在本地单测中被 stub）
    testImplementation("org.json:json:20240303")
    // T3.2：迁移器 JVM 测试——Robolectric 提供内存版 SQLiteDatabase，CI 无需模拟器即可回归迁移守卫
    testImplementation("org.robolectric:robolectric:4.17")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

// 将 AGP 9 内置 Kotlin 编译的主代码、单元测试类、Java 编译产物（如 BuildConfig）
// 与运行时 R.jar（含真实链接后的资源 ID，覆盖本应用及 AndroidX/Material 的 R$*）
// 一并打包为 jar，供 testDebugUnitTest 运行时 classpath 使用。
// 项目路径含中文与空格，AGP 测试 worker 对此类 classpath 条目解码异常导致 ClassNotFoundException
// （含 f2b0f1b 后 CulturalPassportView 引用 R.attr.rtGlassStroke 触发的 R$attr 缺失）；
// 故输出到纯 ASCII 的系统临时目录，绕开非 ASCII 条目（jar 约 3MB，远低于 C 盘 50MB 保护线）。
val unitTestTempDir = file(System.getProperty("java.io.tmpdir") + "/readtrace-unit-tests")
val hasNonAsciiProjectPath = projectDir.absolutePath.any { it.code > 127 }

val unitTestAsciiConfigDir = layout.buildDirectory.dir("intermediates/unit_test_ascii_config")
val prepareUnitTestAsciiConfig = tasks.register("prepareUnitTestAsciiConfig") {
    dependsOn(
        tasks.matching {
            it.name == "packageDebugUnitTestForUnitTest" ||
                it.name == "processDebugUnitTestManifest" ||
                it.name == "generateDebugUnitTestConfig"
        },
    )
    onlyIf { hasNonAsciiProjectPath }
    outputs.dir(unitTestAsciiConfigDir)
    doLast {
        unitTestTempDir.mkdirs()
        val srcManifest = layout.buildDirectory
            .file("intermediates/packaged_manifests/debugUnitTest/processDebugUnitTestManifest/AndroidManifest.xml")
            .get().asFile
        val srcApk = layout.buildDirectory
            .file("intermediates/apk_for_local_test/debugUnitTest/packageDebugUnitTestForUnitTest/apk-for-local-test.ap_")
            .get().asFile
        val dstManifest = File(unitTestTempDir, "AndroidManifest.xml")
        val dstApk = File(unitTestTempDir, "apk-for-local-test.ap_")
        if (srcManifest.exists()) srcManifest.copyTo(dstManifest, overwrite = true)
        if (srcApk.exists()) srcApk.copyTo(dstApk, overwrite = true)

        val srcConfig = layout.buildDirectory
            .file("intermediates/unit_test_config_directory/debugUnitTest/generateDebugUnitTestConfig/out/com/android/tools/test_config.properties")
            .get().asFile
        val props = Properties()
        if (srcConfig.exists()) srcConfig.inputStream().use { props.load(it) }
        props.setProperty("android_custom_package", "com.example.readtrace")
        if (dstManifest.exists()) props.setProperty("android_merged_manifest", dstManifest.absolutePath.replace('\\', '/'))
        if (dstApk.exists()) props.setProperty("android_resource_apk", dstApk.absolutePath.replace('\\', '/'))

        val outFile = File(unitTestAsciiConfigDir.get().asFile, "com/android/tools/test_config.properties")
        outFile.parentFile.mkdirs()
        outFile.outputStream().use { props.store(it, "ASCII-path wrapper for Robolectric on non-ASCII Windows workspace") }
    }
}

val unitTestKotlinClassesJar = tasks.register<Jar>("packageDebugUnitTestKotlinClasses") {
    dependsOn(
        tasks.matching {
            it.name == "compileDebugKotlin" ||
                it.name == "compileDebugUnitTestKotlin" ||
                it.name == "compileDebugJavaWithJavac" ||
                it.name == "processDebugResources" ||
                it.name == "prepareUnitTestAsciiConfig"
        },
    )
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    from(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"))
    from(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debugUnitTest/compileDebugUnitTestKotlin/classes"))
    from(layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes"))
    from(
        layout.buildDirectory
            .file("intermediates/compile_and_runtime_r_class_jar/debug/processDebugResources/R.jar")
            .map { zipTree(it) },
    )
    if (hasNonAsciiProjectPath) {
        from(unitTestAsciiConfigDir)
    }
    archiveFileName.set("readtrace-unit-test-classes.jar")
    destinationDirectory.set(unitTestTempDir)
}

// T1.1：任务图中含 release 变体任务但缺少正式签名配置时，构建即失败——
// 防止公开口令（android）的 debug key 签名的安装包被当作正式包发布。
gradle.taskGraph.whenReady {
    val requestsReleaseVariant = allTasks.any { it.name.contains("Release") }
    if (requestsReleaseVariant && !keystorePropertiesFile.exists()) {
        throw GradleException(
            "检测到 release 构建任务，但缺少 keystore.properties 正式签名配置。\n" +
                "为防止 debug 签名的安装包被当作正式包发布，本次构建已阻止。" +
                "如仅构建 debug 包，请使用不含 release 变体的任务（如 assembleDebug）。"
        )
    }
}
