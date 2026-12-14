// build-logic —— 各 KMP 模块共用的约定插件（目标平台、compileSdk、wasm、测试落盘根）。
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"

// `kotlin-dsl` 默认带 Gradle 内嵌版本的 KGP（低于 2.4.20 有 GHSA-r937-wjx7-w2jp），统一到工程用的 Kotlin 版本（#735）。
val kotlinVersion = Regex("""(?m)^kotlin\s*=\s*"([^"]+)"""")
    .find(file("../gradle/libs.versions.toml").readText())!!.groupValues[1]
gradle.rootProject {
    buildscript.configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") useVersion(kotlinVersion)
        }
    }
}
