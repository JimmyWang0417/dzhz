// :feature:community —— 社区（GitHub Discussions）、搭子匹配、反馈。只依赖 :shared:*，不依赖别的 feature。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

kotlin {
    sourceSets {
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.navigationevent.compose)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
        }
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:navigation"))
            api(project(":shared:designsystem"))
            api(project(":shared:network"))
            // 头像用 Coil（全 KMP）；`coil-network-okhttp` 留在 :app。正文渲染在 :shared:designsystem 的 GithubMarkdown。
            api(libs.coil.compose)
            implementation(libs.jetbrains.markdown)
        }
    }
}

// 问答自己的排序、切词和页面文案；同义词、功能叫法、套话和首页搜索共用，在 shared/navigation/search-words
val embedQaDictionary = tasks.register<EmbedJsonTask>("embedQaDictionary") {
    sources.from(fileTree("dictionary") { include("*.json") })
    packageName.set("com.xjtu.toolbox.feedback")
    constantName.set("QA_DICTIONARY_JSON")
    outputDir.set(layout.buildDirectory.dir("generated/qaDictionary/kotlin"))
}

kotlin.sourceSets.commonMain { kotlin.srcDir(embedQaDictionary.flatMap { it.outputDir }) }
