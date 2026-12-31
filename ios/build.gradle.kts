// :ios —— iOS 壳：导出给 Xcode 的静态 framework `ToolboxKit`（Xcode 工程在 iosApp/，用 XcodeGen 生成）。
// :core 给界面与演示数据，:shared:data 给手机直连学校的登录与取数（Ktor），:data 给通知检查和学辅资料页。
// 只有 iOS 两个目标：没有 android / jvm / wasm，所以不走 toolbox.kmp.* 约定插件。
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("toolbox.kmp.l10n")
}

// 本地开关：`toolbox.ios=false`（用户级 ~/.gradle/gradle.properties 或 -Ptoolbox.ios=false）时不声明任何目标，
// 本模块就是空壳，只做 Android 的人同步工程不受影响。CI 必须保持开启。
val iosEnabled = (findProperty("toolbox.ios") as? String)?.trim()?.lowercase() != "false"

kotlin {
    if (iosEnabled) {
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "ToolboxKit"
                // 静态库：Xcode 侧不用嵌入 / 签名动态 framework
                isStatic = true
                // 不设会在链接时警告「Cannot infer a bundle ID」
                binaryOption("bundleId", "com.xjtu.toolbox.kit")
            }
        }
    }

    compilerOptions {
        optIn.add("kotlinx.cinterop.ExperimentalForeignApi")
        optIn.add("kotlinx.cinterop.BetaInteropApi")
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        commonMain.dependencies {
            // :core 用 api 转发全部 :shared:{model,navigation,designsystem,network} 与 :feature:*（Compose、miuix、Ktor 也在里面）
            implementation(project(":core"))
            implementation(project(":shared:data"))
            implementation(project(":data"))
            implementation(project(":feature:termreport"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}

// CI 或本机通过 -PiosSimulatorDevice=<UDID> 指定已安装的模拟器，避免固定机型名在旧/新 Xcode 镜像上找不到。
val iosSimulatorDevice = providers.gradleProperty("iosSimulatorDevice")
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    iosSimulatorDevice.orNull?.takeIf { it.isNotBlank() }?.let { device.set(it) }
}
