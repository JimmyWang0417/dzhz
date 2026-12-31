// guard —— 扫描全仓库源码的规则检查，独立构建，不依赖任何业务模块。
// 跑法：./gradlew -p guard test
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "guard"
