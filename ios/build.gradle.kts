// :ios —— iOS 壳：导出给 Xcode 的静态 framework `ToolboxKit`（Xcode 工程在 iosApp/，用 XcodeGen 生成）。
// :core 给界面与演示数据，:shared:data 给手机直连学校的登录与取数（Ktor）。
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

// :data 还只有 jvm 与 android 两个目标（公开签名里有 OkHttp），里面不碰 Java 的那些文件在这里直接当源码编进来，
// 与鸿蒙端同一个做法。等 :data 拆出 iOS 目标后删掉这一段，改成依赖它。
val portableData = listOf(
    "com/xjtu/toolbox/agent/AgentDocumentPages.kt",
    "com/xjtu/toolbox/notification/CampusCardReminder.kt",
    "com/xjtu/toolbox/notification/CampusReminderWork.kt",
    "com/xjtu/toolbox/notification/CommunityWatch.kt",
    "com/xjtu/toolbox/notification/ExamChangeTracker.kt",
    "com/xjtu/toolbox/notification/GradeCursorStore.kt",
    "com/xjtu/toolbox/notification/GradeReminder.kt",
    "com/xjtu/toolbox/notification/LmsNoticeHandoff.kt",
    "com/xjtu/toolbox/notification/LmsReminder.kt",
    "com/xjtu/toolbox/notification/ReminderRules.kt",
    "com/xjtu/toolbox/notification/ReminderState.kt",
    "com/xjtu/toolbox/notification/ScheduleReminder.kt",
    "com/xjtu/toolbox/notification/SelfTodoReminderPlan.kt",
    "com/xjtu/toolbox/zyxf/ZyxfAgentQuery.kt",
    "com/xjtu/toolbox/zyxf/ZyxfApi.kt",
    "com/xjtu/toolbox/zyxf/ZyxfBrowseScreen.kt",
    "com/xjtu/toolbox/zyxf/ZyxfBrowseViewModel.kt",
    "com/xjtu/toolbox/zyxf/ZyxfContent.kt",
    "com/xjtu/toolbox/zyxf/ZyxfEntryRows.kt",
    "com/xjtu/toolbox/zyxf/ZyxfTransfer.kt",
)
val portableSources = tasks.register<Sync>("portableSources") {
    from(rootProject.file("data/src/commonMain/kotlin")) { include(portableData) }
    // 这些公共源码引用 :data 生成的 DataStrings，iOS 不直接依赖 :data。
    dependsOn(":data:generateL10n")
    from(project(":data").layout.buildDirectory.dir("generated/l10n/kotlin"))
    into(layout.buildDirectory.dir("portable"))
}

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
        commonMain { kotlin.srcDir(portableSources) }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        commonMain.dependencies {
            // :core 用 api 转发全部 :shared:{model,navigation,designsystem,network} 与 :feature:*（Compose、miuix、Ktor 也在里面）
            implementation(project(":core"))
            implementation(project(":shared:data"))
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
