// :shared:model —— 纯 Kotlin：数据类、领域接口（各域 *Source）、Agent 工具接口、不含 Compose 的平台缝（expect/actual）。
plugins {
    id("toolbox.kmp.library")
}

// PluginUi.kt 留在 plugin/api/src/main/java/... 供外部插件模板直接拉取原始文件；
// 这里同步进 :shared:model 的 commonMain，让各端与 :plugin:api 共享同一份 UiNode 类。
val syncPluginUi = tasks.register<Sync>("syncPluginUi") {
    from(rootProject.file("plugin/api/src/main/java")) {
        include("com/xjtu/toolbox/plugin/api/PluginUi.kt")
    }
    into(layout.buildDirectory.dir("generated/pluginUi/kotlin"))
}

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir(syncPluginUi)
        }
        commonMain.dependencies {
            // 拼音搜索匹配：各功能模块经 :shared:model 拿到 matchesSearch
            api(libs.kmp.pinyin)
            // ⚠️ 唯一例外：`InboxStore.version` 是 Compose 快照状态（界面靠它重组），只要 runtime，不开 Compose 编译器插件。
            implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
        }
        // zxing 只有 JVM jar ⇒ 只能放在 android/jvm 的 actual 源集里。
        androidMain.dependencies {
            implementation(libs.zxing.core)
        }
        jvmMain.dependencies {
            implementation(libs.zxing.core)
        }
        wasmJsMain.dependencies {
            implementation(libs.kotlinx.browser)
        }
    }
}
