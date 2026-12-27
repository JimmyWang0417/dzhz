plugins {
    `kotlin-dsl`
}

// compileOnly：AGP / KGP / CMP 在运行期用根工程 `apply false` 钉死的那一份，约定插件不再带第二份上 classpath。
dependencies {
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    compileOnly("org.jetbrains.compose:compose-gradle-plugin:${libs.versions.composeMultiplatform.get()}")
    // ComposeLookaheadPatch 写 ASM 访问器；运行期用 AGP 自带的那份。版本与 AGP 依赖的一致（buildEnvironment 可查），
    // 构建机缓存里本来就有，不用再从 Maven Central 下载（新版本曾被限流 429）
    compileOnly("org.ow2.asm:asm:9.9")

    testImplementation(kotlin("test-junit"))
}

kotlin {
    compilerOptions {
        // KGP 的元数据版本可能比 Gradle 内嵌的 Kotlin 新。
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

gradlePlugin {
    plugins {
        register("kmpLibrary") {
            id = "toolbox.kmp.library"
            implementationClass = "KmpLibraryConventionPlugin"
        }
        register("kmpJvmAndroid") {
            id = "toolbox.kmp.jvm-android"
            implementationClass = "KmpJvmAndroidConventionPlugin"
        }
        register("kmpMobileJvm") {
            id = "toolbox.kmp.mobile-jvm"
            implementationClass = "KmpMobileJvmConventionPlugin"
        }
        register("kmpCompose") {
            id = "toolbox.kmp.compose"
            implementationClass = "KmpComposeConventionPlugin"
        }
        register("composeLookaheadPatch") {
            id = "toolbox.compose.lookahead-patch"
            implementationClass = "ComposeLookaheadPatchPlugin"
        }
        register("kmpL10n") {
            id = "toolbox.kmp.l10n"
            implementationClass = "L10nConventionPlugin"
        }
    }
}
