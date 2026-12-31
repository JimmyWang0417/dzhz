// :shared:designsystem —— 盒子自己的那部分界面：主题包、课程颜色、小岱卡片、GitHub 帖子渲染。通用控件在组件库 compose-dzhz-ui 里。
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
        // 桌面、Web、iOS 共用的 Skia 实现，鸿蒙也接这里
        val skikoMain = create("skikoMain") { dependsOn(commonMain.get()) }
        jvmMain.get().dependsOn(skikoMain)
        wasmJsMain.get().dependsOn(skikoMain)
        // 手写了 dependsOn，默认层级模板不再套用，iosMain 要自己建
        if ((findProperty("toolbox.ios") as? String)?.trim()?.lowercase() != "false") {
            val iosMain = create("iosMain") { dependsOn(skikoMain) }
            getByName("iosArm64Main").dependsOn(iosMain)
            getByName("iosSimulatorArm64Main").dependsOn(iosMain)
        }
        commonMain.dependencies {
            api(project(":shared:model"))
            api(libs.dzhz.ui)
            api(libs.dzhz.markdown)
            // PidaiInsightCard 的未配置提示要从 LocalOpenAgentSettings 读壳接的跳转口子
            implementation(project(":shared:navigation"))
            implementation(compose.components.resources)
            // GithubMarkdown：GFM 渲染与 Coil 取图（全 KMP）；网络取图组件由各端自己加（Android 在 :app）
            implementation(libs.coil.compose)
            implementation(libs.markdown.renderer)
            implementation(libs.markdown.renderer.coil3)
            // markdownSummary 要用 AST，版本跟 renderer 走
            implementation(libs.jetbrains.markdown)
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
