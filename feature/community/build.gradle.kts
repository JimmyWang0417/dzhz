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

// 将同一份 UTF-8 词典嵌入所有端。同步搜索无需文件 I/O，也无需等 Web 资源下载。
val embedQaDictionary = tasks.register("embedQaDictionary") {
    val sources = fileTree("dictionary") { include("*.json") }
    val output = layout.buildDirectory.dir("generated/qaDictionary/kotlin").get().asFile
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(output)
    doLast {
        val data = sources.files.sortedBy { it.name }.joinToString(",\n", prefix = "{", postfix = "}") { file ->
            require(file.nameWithoutExtension.matches(Regex("[a-zA-Z]+")))
            "\"${file.nameWithoutExtension}\":${file.readText()}"
        }
        val text = data.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("$", "\\$").replace("\r", "\\r").replace("\n", "\\n")
        output.mkdirs()
        output.resolve("QaDictionaryData.kt").writeText(
            "package com.xjtu.toolbox.feedback\n\ninternal const val QA_DICTIONARY_JSON = \"$text\"\n"
        )
    }
}

kotlin.sourceSets.commonMain { kotlin.srcDir(embedQaDictionary) }
