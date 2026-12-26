// :shared:designsystem —— MIUIX 主题、玻璃效果、通用组件与 Compose 侧的平台缝。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.ui.l10n")
    objectName.set("CommonStrings")
}

kotlin {
    sourceSets {
        // 桌面、Web、iOS 共用的 Skia 实现，鸿蒙也接这里（同 :thirdparty:backdrop）
        val skikoMain = create("skikoMain") { dependsOn(commonMain.get()) }
        jvmMain.get().dependsOn(skikoMain)
        wasmJsMain.get().dependsOn(skikoMain)
        // 手写了 dependsOn，默认层级模板不再套用，iosMain 要自己建（写法和开关同 :thirdparty:backdrop）
        if ((findProperty("toolbox.ios") as? String)?.trim()?.lowercase() != "false") {
            val iosMain = create("iosMain") { dependsOn(skikoMain) }
            getByName("iosArm64Main").dependsOn(iosMain)
            getByName("iosSimulatorArm64Main").dependsOn(iosMain)
        }
        commonMain.dependencies {
            api(project(":shared:model"))
            // PidaiInsightCard 的未配置提示要从 LocalOpenAgentSettings 读壳接的跳转口子
            implementation(project(":shared:navigation"))
            implementation(compose.components.resources)
            implementation(libs.latex.renderer)
            implementation(libs.latex.fonts.katex)
            // GithubMarkdown：GFM 渲染与 Coil 取图（全 KMP）；网络取图组件由各端自己加（Android 在 :app）
            implementation(libs.coil.compose)
            implementation(libs.markdown.renderer)
            implementation(libs.markdown.renderer.coil3)
            // 代码块染色（#739）
            implementation(libs.highlights)
            // markdownSummary 要用 AST，版本跟 renderer 走
            implementation(libs.jetbrains.markdown)
            // 加载动画的形变（全 KMP）
            implementation(libs.androidx.graphics.shapes)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.activity.compose)
        }
        jvmTest.dependencies {
            // 下拉刷新的手势测试：离屏渲染 + 虚拟时钟推进刷新圈停留时长
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.test)
        }
        wasmJsMain.dependencies {
            implementation(libs.kotlinx.browser)
        }
    }
}

// GlassHostGuardTest 扫全仓生产源码（#992）。那些源码不是 jvmTest 的声明输入：不声明的话，
// 源码改了而测试类没变时任务会被当成 UP-TO-DATE、或从构建缓存取旧结果，新写的违规漏过去。
// 模块目录只有一、两层深（app/、shared/designsystem/），不往隐藏目录（.claude 下的 worktree）里找
tasks.named<Test>("jvmTest") {
    inputs.files(
        rootProject.fileTree(rootProject.projectDir) {
            include(
                "*/src/*Main/**/*.kt", "*/*/src/*Main/**/*.kt",
                // :app 这类安卓模块的生产源集是 src/main
                "*/src/main/**/*.kt", "*/*/src/main/**/*.kt",
            )
            exclude("**/build/**", ".*/**")
        },
    ).withPropertyName("glassGuardScannedSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
