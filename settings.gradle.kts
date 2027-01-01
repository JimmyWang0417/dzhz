pluginManagement {
    // 约定插件：toolbox.kmp.library / toolbox.kmp.jvm-android / toolbox.kmp.compose
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    // 不用 FAIL_ON_PROJECT_REPOS：KGP 会以工程级仓库加 Node/Yarn 发行包且无法关掉；PREFER_SETTINGS 下工程级仓库被忽略。
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        // 金标联盟 SharedViewKit（一镜到底）发布在联盟内测 Nexus：HTTP + 内测仓库，
        // 只对 gsai.sdk 生效，版本在 gradle/libs.versions.toml 里钉死。
        maven {
            url = uri("http://nexus.itgsa.com:5566/repository/sharedViewKit/")
            isAllowInsecureProtocol = true
            content { includeGroup("gsai.sdk") }
        }
        // Node / Yarn 发行包，includeModule 锁死到这两个构件；Yarn 在 GitHub Releases，校园网要走代理。
        ivy("https://nodejs.org/dist") {
            name = "Node Distributions at https://nodejs.org/dist"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("org.nodejs", "node") }
        }
        ivy("https://github.com/yarnpkg/yarn/releases/download") {
            name = "Yarn Distributions at https://github.com/yarnpkg/yarn/releases/download"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.yarnpkg", "yarn") }
        }
        // binaryen（wasm 发布产物要用）：KGP 以工程级仓库加，PREFER_SETTINGS 下会被忽略，所以在这里声明；缺了报 `Could not find com.github.webassembly:binaryen`。
        ivy("https://github.com/WebAssembly/binaryen/releases/download") {
            name = "Binaryen Distributions at https://github.com/WebAssembly/binaryen/releases/download"
            patternLayout { artifact("version_[revision]/binaryen-version_[revision]-[classifier].[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.github.webassembly", "binaryen") }
        }
    }
}

rootProject.name = "XJTUToolBox"
include(":app")
// 只在本地/CI 手动跑 generateBaselineProfile 时用到；日常 assemble 不会构建它的测试代码
include(":baselineprofile")
include(":core")
// 组件库 compose-dzhz-ui（控件、玻璃、转场、卡片板）直接引源码。默认用子模块 thirdparty/compose-dzhz-ui；
// 同时改库的人在 local.properties 里写 dzhz.ui.dir=本机的库目录，两边一起编。
val dzhzUiDir = java.util.Properties()
    .apply { file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
    .getProperty("dzhz.ui.dir")?.let(::file) ?: file("thirdparty/compose-dzhz-ui")
// 刚克隆、或者 CI 没拉子模块时目录是空的，自己拉一次
if (!dzhzUiDir.resolve("settings.gradle.kts").isFile && dzhzUiDir == file("thirdparty/compose-dzhz-ui")) {
    providers.exec { commandLine("git", "submodule", "update", "--init", "--depth", "1", "thirdparty/compose-dzhz-ui") }.result.get()
}
includeBuild(dzhzUiDir) {
    dependencySubstitution {
        substitute(module("io.github.dzhz:ui")).using(project(":ui"))
        substitute(module("io.github.dzhz:markdown")).using(project(":markdown"))
        substitute(module("io.github.dzhz:rive")).using(project(":rive"))
    }
}
// vendor 进来的 xjtu-dzhz/kmp-pinyin（见 thirdparty/pinyin/README.md）；同样由根 build.gradle.kts 顶替 Maven 坐标。
include(":thirdparty:pinyin")
include(":web")
include(":data")

// 假校园上游：只给测试与离屏证据用，不进任何交付物。
include(":testkit")

include(":desktop")

include(":server")

// iOS 壳：导出给 Xcode 的 framework（Xcode 工程在 iosApp/）。
include(":ios")

// ── 模块拆分：共享层（:shared:*）与功能模块（:feature:*）。:core / :data 只剩壳与残留（依赖方向见 CONTRIBUTING.md §4）──
include(":shared:model")
include(":shared:navigation")
include(":shared:designsystem")
include(":shared:network")
include(":shared:data")
include(":feature:account")
include(":feature:agent")
include(":feature:agent-rive")
include(":feature:attendance")
include(":feature:campus")
include(":feature:community")
include(":feature:game")
include(":feature:home")
include(":feature:jiaocai")
include(":feature:library")
include(":feature:lms")
include(":feature:notice")
include(":feature:schedule")
include(":feature:score")
include(":feature:settings")
include(":feature:termreport")
include(":feature:webvpn")

// 插件系统：稳定的插件 API（Android AAR）+ 一个可安装的样例插件 APK。
include(":plugin:api")


// ── 依赖安全底线（#735）────────────────────────────────────────────────────────
// Dependabot 报的漏洞都在间接依赖里：AGP 等插件带进构建 classpath，androidx tracing 带进运行期。
// 请求到的版本低于修复版就抬到修复版，只抬不降；没用到这些库的配置不受影响。
val securityFloors = mapOf(
    // AGP 9.4.1（构建 classpath、lint）+ androidx camera-video / media3-common（App 运行期，-android）；GHSA-xxph-c9ww-hj94
    "com.google.guava:guava" to "33.7.2-jre",
    // AGP builder / apkzlib / sdk-common（构建 classpath、lint）；GHSA-9pwp-9qqc-pr26、GHSA-qp49-qgx5-5m26
    "org.bouncycastle:bcprov-jdk18on" to "1.85",
    // AGP sdk-common（构建 classpath、lint）；GHSA-wg6q-6289-32hp（1.84 起修复，与 bcprov 对齐到 1.85）
    "org.bouncycastle:bcpkix-jdk18on" to "1.85",
    // bcpkix 的伴生模块，与 bcprov 同版本对齐，无单独告警
    "org.bouncycastle:bcutil-jdk18on" to "1.85",
    // androidx.tracing:tracing-wire-android（debug 运行期 / 单测）；GHSA-9rm7-3qhh-h2mc
    "com.squareup.wire:wire-runtime" to "6.4.5",
    // wire-runtime 的 JVM 变体，跟随上一条
    "com.squareup.wire:wire-runtime-jvm" to "6.4.5",
    // AGP 带的 bundletool 1.18.3（构建 classpath）；GHSA-3677-xxcr-wjqv
    "org.bitbucket.b_c:jose4j" to "0.9.6",
    // AGP 带的 jetifier-processor（构建 classpath）；GHSA-2363-cqg2-863c
    "org.jdom:jdom2" to "2.0.6.1",
    // AGP sdklib → commons-compress（构建 classpath、lint）；GHSA-j288-q9x7-2f5v
    "org.apache.commons:commons-lang3" to "3.18.0",
    // AGP sdklib → httpmime（构建 classpath、lint）；GHSA-7r82-7xv7-xcpj
    "org.apache.httpcomponents:httpclient" to "4.5.14",
)

fun isBelow(version: String, floor: String): Boolean {
    val a = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val b = floor.substringBefore('-').split('.').map { it.toInt() }
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x < y
    }
    return false
}

gradle.allprojects {
    listOf(buildscript.configurations, configurations).forEach { container ->
        container.configureEach {
            resolutionStrategy.eachDependency {
                val floor = securityFloors["${requested.group}:${requested.name}"] ?: return@eachDependency
                val version = requested.version?.takeIf { it.isNotEmpty() && it[0].isDigit() } ?: return@eachDependency
                if (!isBelow(version, floor)) return@eachDependency
                // guava 的 -jre / -android 后缀沿用请求的，请求不带就用底线自带的
                val suffix = version.substringAfter('-', "").ifEmpty { floor.substringAfter('-', "") }
                useVersion(floor.substringBefore('-') + if (suffix.isEmpty()) "" else "-$suffix")
                because("#735 安全底线")
            }
        }
    }
}
