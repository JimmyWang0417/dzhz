plugins {
    kotlin("multiplatform") version "2.4.21-0.1.0"
    kotlin("plugin.serialization") version "2.4.21-0.1.0"
    kotlin("plugin.compose") version "2.4.21-0.1.0"
    id("org.jetbrains.compose") version "1.12.0-0.1.0"
}

apply(from = rootProject.file("miuix.gradle.kts"))
apply(from = rootProject.file("tools/lms.gradle.kts"))

val cmp = "1.12.0-0.1.0"
val repo = rootDir.parentFile
val projectArtwork = providers.environmentVariable("DZHZ_ARTWORK_AUTHORIZED").orNull == "true"

// Use the same version as the APK and the generated HAP manifest for bulletin targeting.
val phoneVersion = tasks.register("phoneVersion") {
    val app = repo.resolve("app/build.gradle.kts")
    val output = layout.buildDirectory.dir("phoneVersion")
    val requestedName = providers.environmentVariable("DZHZ_VERSION_NAME").orElse("")
    val requestedCode = providers.environmentVariable("DZHZ_VERSION_CODE").orElse("")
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
            "package com.xjtu.toolbox.harmony\ninternal const val PHONE_VERSION = \"$name\"\ninternal const val PHONE_CODE = $code\n",
        )
    }
}

// Compile only dependencies needed by the mobile screens. No generated code is committed.
val portableSources = tasks.register<Sync>("portableSources") {
    inputs.file(buildFile)
    from(tasks.named("lmsParsers"))
    into(layout.buildDirectory.dir("portable"))
    from(zipTree(rootProject.file(".deps/shapes.jar"))) { include("commonMain/**/*.kt") }
    for (feature in listOf("campus", "account", "score")) {
        from(repo.resolve("feature/$feature/src/commonMain/kotlin")) {
            exclude("**/DemoAccounts.kt", "**/degree/**")
            filesMatching("**/EmptyRoomViewModel.kt") {
                filter { line: String -> line.replace("source is com.xjtu.toolbox.demo.DemoEmptyRoomSource", "false") }
            }

        }
    }
}

// Resource names must be identical to the existing shared Skiko actuals.
compose.resources {
    packageOfResClass = "xjtutoolbox.shared.designsystem.generated.resources"
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = provider { repo.resolve("shared/designsystem/src/jvmMain/composeResources") }
            .let { layout.dir(it) },
    )
}

val skikoActuals = tasks.register<Sync>("skikoActuals") {
    inputs.file(buildFile)
    inputs.property("projectArtwork", projectArtwork)
    into(layout.buildDirectory.dir("skiko-actuals"))
    from(repo.resolve("data/src/commonMain/kotlin")) {
        include("**/zyxf/ZyxfBrowseScreen.kt", "**/zyxf/ZyxfBrowseViewModel.kt", "**/zyxf/ZyxfEntryRows.kt")
        filesMatching("**/zyxf/ZyxfEntryRows.kt") {
            filter { line: String ->
                if (line.startsWith("import java.")) null
                else line.replace("SimpleDateFormat(\"yyyy-MM-dd HH:mm\", Locale.CHINA).format(Date(it))", "zyxfUploadedAt(it)")
            }
        }
        filesMatching("**/zyxf/ZyxfBrowseViewModel.kt") {
            filter { line: String -> line.replace("Dispatchers.IO", "Dispatchers.Default") }
        }
    }

    from(repo.resolve("shared/designsystem/src/jvmMain/kotlin")) {
        if (!projectArtwork) exclude("**/JiaoxiaoxiAvatar.jvm.kt")
        exclude("**/Share.jvm.kt", "**/TextFile.jvm.kt", "**/ImageDecode.jvm.kt", "**/HeroImageApi.jvm.kt",
            "**/CouiGlassBarSeam.jvm.kt", "**/Haptics.jvm.kt", "**/Dialer.jvm.kt", "**/KeepScreenOn.jvm.kt",
            "**/SensitiveContent.jvm.kt", "**/PlatformSystemBars.jvm.kt")
    }
    from(repo.resolve("feature/jiaocai/src/jvmMain/kotlin")) {
        include("**/TextbookStrokePrediction.jvm.kt")
    }
    from(repo.resolve("thirdparty/backdrop/src/skikoMain/kotlin"))
}

// Use source roots, never JVM/Android artifacts or the desktop serve implementation.
kotlin {
    listOf(ohosArm64(), ohosX64()).forEach { target ->
        target.binaries.sharedLib(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.DEBUG)) {
            baseName = "kn"
            export("org.jetbrains.compose.export:export:$cmp")
        }
    }
    sourceSets {
        commonMain {
            val modules = listOf("shared/model", "shared/designsystem", "shared/network", "shared/navigation",
                "thirdparty/backdrop", "thirdparty/pinyin", "feature/home", "feature/schedule", "feature/agent", "core",
                "feature/notice", "feature/lms", "feature/library", "feature/jiaocai", "feature/settings")
            modules.forEach { kotlin.srcDir(repo.resolve("$it/src/commonMain/kotlin")) }
            kotlin.srcDir(rootProject.file(".deps/icons"))
            kotlin.exclude("**/ui/markdown/CodeHighlight.kt", "**/ui/markdown/MarkdownSummary.kt",
                "**/ui/markdown/GithubMarkdown.kt", "**/ui/markdown/MarkdownText.kt", "**/archive/**")
            kotlin.srcDir(tasks.named("miuixCommon"))
            kotlin.exclude("**/demo/**", "**/platform/BackHandler.kt")
            kotlin.srcDir(portableSources)
            kotlin.srcDir(phoneVersion)
            dependencies {
                implementation("org.jetbrains.compose.foundation:foundation:$cmp")
                implementation("org.jetbrains.compose.material3:material3:$cmp")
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
        ohosMain {
            kotlin.srcDir(skikoActuals)
            if (projectArtwork) kotlin.exclude("**/Avatar.ohos.kt")
            kotlin.srcDir(tasks.named("miuixOhos"))
            dependencies {
                api("org.jetbrains.compose.export:export:$cmp")
            }
        }
    }
}
