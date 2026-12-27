// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    // 版本必须在根工程钉死：miuix 的 composite build 也往 classpath 上放了一份 AGP，
    // 子工程再带版本请求会撞上"已在 classpath 且版本未知"而解析失败。
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.baselineprofile) apply false
    // KMP / Compose / JVM 插件同样必须在根工程钉死版本，子工程只用 bare id。
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}

// vendor 进来的 backdrop 顶替 Maven 上的 io.github.kyant0:backdrop：`toolbox.kmp.compose`
// 仍然 `api` 那条坐标，这里统一换成 :thirdparty:backdrop，于是现有十来处 `drawBackdrop`
// 调用点一行都不用改。顶替只在这一处声明，别在子工程里再写一遍。
// kmp-pinyin 同理：xjtu-dzhz/kmp-pinyin 还没发到 Maven Central，先 vendor 一份，发布后删掉 :thirdparty:pinyin 即可。
allprojects {
    // 两个 vendor 模块自己就是实现，不能再被顶替成「依赖自己」
    if (path == ":thirdparty:backdrop" || path == ":thirdparty:pinyin") return@allprojects
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("io.github.kyant0:backdrop"))
                .using(project(":thirdparty:backdrop"))
                .because("本地 vendor：为「不采样」档加 sampling 开关，视觉代码与上游 2.0.1 一致")
            substitute(module("io.github.xjtu-dzhz:kmp-pinyin"))
                .using(project(":thirdparty:pinyin"))
                .because("上游还没发布到 Maven Central，先用 vendor 的同版本源码")
        }
    }
}
// wasm 的 Node 依赖：ktor 带进来的 ws 8.20.1 有 GHSA-96hv-2xvq-fx4p / GHSA-37g9-w4hg-h9qr，抬到修复版（#735）。
plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnPlugin> {
    org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootExtension.get(project).resolution("ws", "8.23.0")
}

// ── 测试分叉 ────────────────────────────────────────────────────────────────
// Gradle 默认每个 Test 任务只有一个 fork：CI runner 有 4 核，而 `:server:test`
// 单个 JVM 串行要 ~215s，其余的核都在空转，PR 门禁一半时间耗在这一条上。
//
// 分叉是安全的：fork = 独立 JVM，测试用的进程级夹具（假上游 selector / 信任库、
// `dataRootOverride`、临时目录）随 fork 各自一份；假上游监听的是
// `InetSocketAddress("127.0.0.1", 0)` 随机端口，临时目录也走 createTempDirectory。
//
// 数量由 -PtestForks 控制（CI：app job 传 2、jvm job 传 3），本地不传按 2。
subprojects {
    val forks = providers.gradleProperty("testForks").orNull?.toIntOrNull() ?: 2
    tasks.withType<Test>().configureEach {
        maxParallelForks = forks.coerceAtLeast(1)
        // 统一测试默认语言为简体中文，避免英文 CI runner 上既有中文断言漂移；
        // 需要测试英文等语言时在单测内显式调用 AppLocale.overrideForTest(...)。
        systemProperty("user.language", "zh")
        systemProperty("user.country", "CN")
    }
}
