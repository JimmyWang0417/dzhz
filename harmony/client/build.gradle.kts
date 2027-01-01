import java.security.MessageDigest

plugins {
    kotlin("multiplatform") version "2.4.21-0.1.0"
    kotlin("plugin.serialization") version "2.4.21-0.1.0"
    kotlin("plugin.compose") version "2.4.21-0.1.0"
    id("org.jetbrains.compose") version "1.12.0-0.1.0"
}

val cmp = "1.12.0-0.1.0"
val repo = rootDir.parentFile
val uiRoot = repo.resolve("thirdparty/compose-dzhz-ui").takeIf {
    it.resolve("ui/src/commonMain/kotlin").isDirectory
} ?: rootProject.file(".deps/dzhz-ui")
val projectArtwork = providers.environmentVariable("DZHZ_ARTWORK_AUTHORIZED").orNull == "true"

// Use the same version as the APK and the generated HAP manifest for bulletin targeting.
val phoneVersion = tasks.register("phoneVersion") {
    val app = repo.resolve("app/build.gradle.kts")
    val output = layout.buildDirectory.dir("phoneVersion")
    val requestedName = providers.environmentVariable("DZHZ_VERSION_NAME").orElse("")
    val requestedCode = providers.environmentVariable("DZHZ_VERSION_CODE").orElse("")
    val market = providers.environmentVariable("DZHZ_APPGALLERY_CHANNEL").orElse("false")
    inputs.property("market", market)
    inputs.file(app)
    inputs.property("versionName", requestedName)
    inputs.property("versionCode", requestedCode)
    outputs.dir(output)
    doLast {
        val source = app.readText()
        val base = Regex("""\bversionName\s*=\s*"([^"]+)"""").find(source)!!.groupValues[1]
        val code = Regex("""\bversionCode\s*=\s*(\d+)""").find(source)!!.groupValues[1].toInt()
        val name = requestedName.get().ifEmpty { base }
        check(requestedName.get().isEmpty() == requestedCode.get().isEmpty())
        check(requestedCode.get().isEmpty() || requestedCode.get() == code.toString())
        check(base.matches(Regex("[0-9A-Za-z_.-]+")) && (name == base ||
            name.matches(Regex("""${Regex.escape(base)}-(dev|beta)\.[1-9]\d*""")))) {
            "Version from Build & Release does not match the Android application"
        }
        val dir = output.get()
        dir.file("version.properties").asFile.writeText("versionName=$name\nversionCode=$code\n")
        dir.file("PhoneVersion.kt").asFile.writeText(
            "package com.xjtu.toolbox.harmony\ninternal const val PHONE_VERSION = \"$name\"\ninternal const val PHONE_CODE = $code\ninternal const val PHONE_PREVIEW = ${name != base}\n" +
                "internal const val APPGALLERY_CHANNEL = ${market.get() == "true"}\n",
        )
    }
}

// 首页搜索与反馈问答沿用 shared/navigation 的词条和生成方式。
val embedSearchWords = tasks.register<EmbedJsonTask>("embedSearchWords") {
    sources.from(fileTree(repo.resolve("shared/navigation/search-words")) { include("*.json") })
    packageName.set("com.xjtu.toolbox.home")
    constantName.set("SEARCH_WORDS_JSON")
    outputDir.set(layout.buildDirectory.dir("generated/searchWords/kotlin"))
}

// 将同一份 UTF-8 词典嵌入鸿蒙客户端，与 feature/community/build.gradle.kts 同源。
val embedQaDictionary = tasks.register("embedQaDictionary") {
    val sources = fileTree(repo.resolve("feature/community/dictionary")) { include("*.json") }
    val output = layout.buildDirectory.dir("generated/qaDictionary/kotlin").get().asFile
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(output)
    doLast {
        val data = sources.files.sortedBy { it.name }.joinToString(",\n", prefix = "{", postfix = "}") { file ->
            require(file.nameWithoutExtension.matches(Regex("[a-zA-Z]+")))
            "\"${file.nameWithoutExtension}\":${file.readText()}"
        }
        require('$' !in data) { "QA dictionary contains '\$', escape it for Kotlin string literals" }
        val literal = groovy.json.JsonOutput.toJson(data)
        output.mkdirs()
        output.resolve("QaDictionaryData.kt").writeText(
            "package com.xjtu.toolbox.feedback\n\ninternal const val QA_DICTIONARY_JSON = $literal\n"
        )
    }
}

// Use the same locale tables and placeholder checks as the other mobile clients.
fun stringsTask(module: String, pkg: String, name: String) =
    tasks.register<GenerateL10nTask>("generate$name") {
        l10nDir.set(repo.resolve("$module/src/commonMain/l10n"))
        packageName.set("com.xjtu.toolbox.$pkg.l10n")
        objectName.set(name)
        outputDir.set(layout.buildDirectory.dir("generated/l10n/$name"))
    }

val stringTables = listOf(
    stringsTask("shared/network", "network", "NetworkStrings"),
    stringsTask("shared/navigation", "navigation", "NavigationStrings"),
    stringsTask("shared/data", "shared.data", "SharedDataStrings"),
    stringsTask("data", "data", "DataStrings"),
    stringsTask("feature/lms", "lms", "LmsStrings"),
    stringsTask("feature/schedule", "schedule", "ScheduleStrings"),
    stringsTask("feature/settings", "settings", "SettingsStrings"),
    stringsTask("feature/webvpn", "webvpn", "WebVpnStrings"),
    stringsTask("feature/home", "home", "HomeStrings"),
    stringsTask("feature/campus", "campus", "CampusStrings"),
    stringsTask("core", "core", "CoreStrings"),
    stringsTask("feature/agent", "agent", "AgentStrings"),
    stringsTask("feature/account", "account", "AccountStrings"),
    stringsTask("feature/attendance", "attendance", "AttendanceStrings"),
    stringsTask("feature/community", "community", "CommunityStrings"),
    stringsTask("feature/jiaocai", "jiaocai", "JiaocaiStrings"),
    stringsTask("feature/library", "library", "LibraryStrings"),
    stringsTask("feature/notice", "notice", "NoticeStrings"),
    stringsTask("feature/score", "score", "ScoreStrings"),
    stringsTask("shared/designsystem", "ui", "CommonStrings"),
)

// Compile only dependencies needed by the mobile screens. No generated code is committed.
val portableSources = tasks.register<Sync>("portableSources") {
    inputs.file(buildFile)
    from(repo.resolve("shared/data/src/commonMain/kotlin"))
    from(repo.resolve("feature/community/src/commonMain/kotlin")) {
        include("**/feedback/*.kt", "**/community/*.kt", "**/social/MatchScreen.kt")
        exclude("**/community/CommunityCoil.kt")
    }
    from(repo.resolve("data/src/commonMain/kotlin")) {
        include("**/notification/ExamReminderPlan.kt", "**/notification/ExamReminders.kt", "**/notification/ReminderAccountCleanup.kt")
        include("**/sports/MobileFitnessPage.kt", "**/notification/CommunityWatch.kt", "**/notification/ReminderState.kt", "**/notification/ReminderRules.kt", "**/notification/LmsNoticeHandoff.kt", "**/notification/LmsNoticeAckState.kt", "**/notification/CampusCardReminder.kt", "**/notification/GradeCursorStore.kt", "**/notification/GradeReminder.kt", "**/notification/CampusReminderWork.kt", "**/notification/ScheduleReminder.kt", "**/notification/ExamChangeTracker.kt", "**/notification/LmsReminder.kt", "**/notification/SelfTodoReminderPlan.kt", "**/notification/SelfTodoReminderBatch.kt", "**/lms/LmsDueStore.kt", "**/lms/LmsDueCollector.kt", "**/lms/LmsHome.kt", "**/lms/LmsTermOrder.kt", "**/ss/SsActivityScreen.kt", "**/ss/SsActivityViewModel.kt", "**/agent/AgentDocumentCache.kt", "**/agent/AgentDocumentPages.kt")
    }
    from(repo.resolve("data/src/jvmAndAndroidMain/kotlin")) { include("**/agent/CommunityPostAgentTools.kt") }
    into(layout.buildDirectory.dir("portable"))
    from(zipTree(rootProject.file(".deps/shapes.jar"))) { include("commonMain/**/*.kt") }
}

// Licensing changes the resources, never the page or its source set.
val artworkResources = tasks.register<Sync>("artworkResources") {
    inputs.property("projectArtwork", projectArtwork)
    from(repo.resolve("shared/designsystem/src/jvmMain/composeResources")) {
        if (!projectArtwork) exclude("drawable/daizong_avatar.webp")
    }
    into(layout.buildDirectory.dir("artworkResources"))
}

compose.resources {
    packageOfResClass = "xjtutoolbox.shared.designsystem.generated.resources"
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = layout.dir(artworkResources.map { it.destinationDir }),
    )
}

val skikoActuals = tasks.register<Sync>("skikoActuals") {
    inputs.file(buildFile)
    into(layout.buildDirectory.dir("skiko-actuals"))
    from(repo.resolve("data/src/commonMain/kotlin")) {
        include("**/zyxf/ZyxfApi.kt", "**/zyxf/ZyxfAgentQuery.kt", "**/zyxf/ZyxfContent.kt", "**/zyxf/ZyxfTransfer.kt",
            "**/zyxf/ZyxfBrowseScreen.kt", "**/zyxf/ZyxfBrowseViewModel.kt", "**/zyxf/ZyxfEntryRows.kt")
    }

    from(repo.resolve("shared/designsystem/src/jvmMain/kotlin")) {
        exclude("**/LiquidBackground.jvm.kt", "**/Share.jvm.kt", "**/TextFile.jvm.kt", "**/ImageDecode.jvm.kt", "**/HeroImageApi.jvm.kt",
            "**/CouiEffectSupport.jvm.kt", "**/InputProfile.jvm.kt", "**/PlatformFonts.jvm.kt", "**/Dialer.jvm.kt",
            "**/SensitiveContent.jvm.kt")
    }
    from(repo.resolve("feature/jiaocai/src/jvmMain/kotlin")) {
        include("**/TextbookStrokePrediction.jvm.kt")
    }
}

// Compile the original KMP sources until matching OHOS artifacts are available.
val syntaxSources = tasks.register<Sync>("syntaxSources") {
    val catalog = repo.resolve("gradle/libs.versions.toml")
    val lock = rootProject.file("markdown-sources.lock")
    inputs.files(lock, catalog)
    into(layout.buildDirectory.dir("syntaxSources"))
    lock.readLines().forEach { entry ->
        val (key, _, artifact, version, digest) = entry.split(" ")
        val archive = rootProject.file(".deps/$artifact.jar")
        inputs.file(archive)
        doFirst {
            check(key == "transitive" || "$key = \"$version\"" in catalog.readLines()) { "Update $artifact source lock" }
            check(MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).toHexString() == digest) {
                "Invalid $artifact sources. Run harmony/tools/sources.sh"
            }
        }
        from(zipTree(archive)) {
            if (artifact != "latex-renderer-jvm") include("commonMain/**/*.kt", "nativeMain/**/*.kt")
            // Same Skia, Compose Font and resource APIs. Object identity comes from Kotlin/Native.
            if (artifact == "latex-renderer") include("appleMain/**/*.kt")
            if (artifact == "latex-renderer-jvm") {
                include("jvmMain/**/Platform.jvm.kt",
                    "jvmMain/**/ActualResourceCollectors.kt")
            }
        }
    }
    // PlatformType has no OHOS member in 1.6.3. Its unused utility must never
    // become an input to layout or device classification on this target.
    doLast {
        val query = Regex("""\b(getCurrentPlatform|isMobilePlatform)\b""")
        destinationDir.walkTopDown().forEach { source ->
            if (source.extension == "kt" && source.name !in setOf("Platform.kt", "Platform.jvm.kt")) {
                check(!query.containsMatchIn(source.readText())) {
                    "Review platform classification before using ${source.name} on HarmonyOS"
                }
            }
        }
    }
}

// Use source roots, never JVM/Android artifacts or the desktop serve implementation.
kotlin {
    compilerOptions { freeCompilerArgs.add("-Xreturn-value-checker=check") }
    val phoneTargets = mutableListOf(ohosArm64())
    if (providers.environmentVariable("DZHZ_SIMULATOR_PACKAGE").orNull == "true") {
        phoneTargets += ohosX64()
    }
    phoneTargets.forEach { target ->
        target.compilations.getByName("main").cinterops.create("textbookCharset")
        target.compilations.getByName("main").cinterops.create("snapshotLock") { includeDirs("src/nativeInterop/cinterop") }
        target.compilations.getByName("main").cinterops.create("replayRdb") { includeDirs("src/nativeInterop/cinterop") }
        target.compilations.getByName("main").cinterops.create("jsvm") { includeDirs("src/nativeInterop/cinterop") }
        target.binaries.sharedLib(listOf(
            org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.DEBUG,
            org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE,
        )) {
            baseName = "kn"
            export("org.jetbrains.compose.export:export:$cmp")
            linkerOpts("--icf=safe", "--build-id")
            freeCompilerArgs += listOf(
                "-Xbinary=cExportEntryPointsPath=${file("c_export_entry_points.txt").absolutePath}",
            )
            if (buildType == org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE) {
                freeCompilerArgs += listOf(
                    "-Xbinary=smallBinary=true",
                    "-Xbinary=codesizeOpt=true",
                    "-Xbinary=llvmOptimizationLevel=Os",
                    "-Xbinary=runtimeAssertionsMode=ignore",
                    "-Xoverride-konan-properties=clangOptFlags.ohos_arm64=-O1 -ffunction-sections -fdata-sections;clangOptFlags.ohos_x64=-O1 -ffunction-sections -fdata-sections",
                    "-Xbackend-threads=1",
                )
                if (providers.environmentVariable("DZHZ_FULL_LTO").orNull != "true") {
                    freeCompilerArgs += listOf(
                        "-Xdisable-phases=GHAPhase,BuildDFG,DevirtualizationAnalysis,PreCodegenInliner,DCEPhase,Devirtualization,EscapeAnalysis,RemoveRedundantCallsToStaticInitializersPhase",
                        "-Xllvm-lto-passes=internalize,globaldce",
                    )
                }
            }
        }
    }
    sourceSets {
        commonMain {
            for (module in listOf("ui", "markdown", "rive")) kotlin.srcDir(uiRoot.resolve("$module/src/commonMain/kotlin"))
            kotlin.srcDir(uiRoot.resolve("markdown/src/ohosMain/kotlin"))
            val modules = listOf("shared/model", "shared/designsystem", "shared/network", "shared/navigation",
                "thirdparty/pinyin", "feature/game", "feature/home", "feature/schedule", "feature/agent", "core",
                "feature/campus", "feature/attendance", "feature/account", "feature/score", "feature/webvpn",
                "feature/notice", "feature/lms", "feature/library", "feature/jiaocai", "feature/settings",
                "feature/termreport")
            modules.forEach { kotlin.srcDir(repo.resolve("$it/src/commonMain/kotlin")) }
            kotlin.srcDir(repo.resolve("feature/agent-rive/src/commonMain/kotlin"))
            kotlin.srcDir(rootProject.file(".deps/icons"))
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("commonMain") })
            kotlin.exclude("**/ui/markdown/GithubCoil.kt")
            kotlin.exclude("**/DefaultMarkdownBackend.kt")
            kotlin.exclude("**/plugin/PluginUiRenderer.kt")
            kotlin.exclude("**/plugin/UiNodeWireCodec.kt")
            kotlin.exclude("**/plugin/PluginJsPageScreen.kt")
            kotlin.srcDir(portableSources)
            kotlin.srcDir(phoneVersion)
            kotlin.srcDir(embedQaDictionary)
            kotlin.srcDir(embedSearchWords.flatMap { it.outputDir })
            stringTables.forEach { kotlin.srcDir(it) }
            dependencies {
                implementation("io.github.xjtu-dzhz:material-color-utilities:6.1.0-ohos.1")
                implementation("io.github.jimmywang0417:miuix-nav:0.9.5-ohos.1-SNAPSHOT")
                implementation("org.jetbrains.androidx.navigationevent:navigationevent-compose:$cmp")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0-0.1.0")
                implementation("org.jetbrains.compose.foundation:foundation:$cmp")
                implementation("org.jetbrains.compose.material3:material3:$cmp")
                implementation("org.jetbrains.androidx.graphics:graphics-shapes:1.1.0-0.1.0")
                implementation("org.jetbrains.compose.ui:ui-backhandler:$cmp")
                implementation("org.jetbrains.compose.components:components-resources:$cmp")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0-0.1.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0-0.1.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0-0.1.0")
                implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0-0.1.0")
                implementation("io.ktor:ktor-client-content-negotiation:3.5.1-0.1.0")
                implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.1-0.1.0")
                implementation("io.ktor:ktor-client-curl:3.5.1-0.1.0")
            }
        }
        val skikoMain by creating {
            dependsOn(commonMain.get())
            kotlin.srcDir(repo.resolve("shared/designsystem/src/skikoMain/kotlin"))
            kotlin.srcDir(uiRoot.resolve("ui/src/skikoMain/kotlin"))
        }
        ohosMain {
            dependsOn(skikoMain)
            dependsOn(nativeMain.get())
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("nativeMain") })
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("appleMain") })
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("jvmMain") })
            kotlin.srcDir(skikoActuals)
            kotlin.srcDir(uiRoot.resolve("ui/src/ohosMain/kotlin"))
            kotlin.srcDir(uiRoot.resolve("rive/src/ohosMain/kotlin"))
            kotlin.srcDir(repo.resolve("shared/data/src/ktorMain/kotlin"))
            kotlin.srcDir(repo.resolve("data/src/ktorMain/kotlin"))
            dependencies {
                implementation("org.jetbrains.kotlinx:atomicfu:0.33.0-0.1.0")
                api("org.jetbrains.compose.export:export:$cmp")
            }
        }
        ohosArm64Main {
            dependsOn(ohosMain.get())
        }
        if (providers.environmentVariable("DZHZ_SIMULATOR_PACKAGE").orNull == "true") {
            getByName("ohosX64Main").dependsOn(ohosMain.get())
        }
    }
}
