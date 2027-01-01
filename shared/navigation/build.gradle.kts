// :shared:navigation —— `AppRoute`（路由键）与会话失效的路由端口；各端壳负责注册路由。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.navigation.l10n")
    objectName.set("NavigationStrings")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:model"))
            api(libs.dzhz.ui)
        }
        jvmTest.dependencies {
            // 返回手势：离屏场景里真走一遍导航
            implementation(compose.desktop.currentOs)
        }
    }
}

// 首页搜索和反馈问答共用的说法
val embedSearchWords = tasks.register<EmbedJsonTask>("embedSearchWords") {
    sources.from(fileTree("search-words") { include("*.json") })
    packageName.set("com.xjtu.toolbox.home")
    constantName.set("SEARCH_WORDS_JSON")
    outputDir.set(layout.buildDirectory.dir("generated/searchWords/kotlin"))
}

kotlin.sourceSets.commonMain { kotlin.srcDir(embedSearchWords.flatMap { it.outputDir }) }
