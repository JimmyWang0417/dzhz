plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(kotlin("test-junit"))
}

tasks.test {
    // 被扫的源码要声明成输入，否则源码改了、检查没改时会直接取缓存里的旧结果
    inputs.files(
        fileTree(layout.projectDirectory.dir("..")) {
            include("**/*.kt", "**/build.gradle.kts", "settings.gradle.kts")
            exclude(".*/**", "**/build/**", "**/node_modules/**", "thirdparty/**")
        },
    ).withPropertyName("repoSources").withPathSensitivity(PathSensitivity.RELATIVE)
    // 整个仓库的源码会同时留在内存里
    maxHeapSize = "2g"
}
