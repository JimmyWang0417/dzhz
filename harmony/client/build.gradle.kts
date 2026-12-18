import java.security.MessageDigest

plugins {
    kotlin("multiplatform") version "2.4.21-0.1.0"
    kotlin("plugin.serialization") version "2.4.21-0.1.0"
    kotlin("plugin.compose") version "2.4.21-0.1.0"
    id("org.jetbrains.compose") version "1.12.0-0.1.0"
}

apply(from = rootProject.file("miuix.gradle.kts"))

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
    from(repo.resolve("shared/data/src/commonMain/kotlin")) {
        include(rootProject.file("cas-sources.txt").readLines())
    }
    from(repo.resolve("feature/community/src/commonMain/kotlin")) {
        include("**/feedback/*.kt", "**/community/*.kt", "**/social/MatchScreen.kt")
        exclude("**/community/CommunityCoil.kt")
    }
    from(repo.resolve("data/src/commonMain/kotlin")) { include("**/nav/MobileCampusPage.kt", "**/lms/LmsDueInbox.kt", "**/lms/LmsHome.kt", "**/ss/SsActivityScreen.kt", "**/ss/SsActivityViewModel.kt", "**/feedback/MobileFeedbackPolls.kt", "**/bulletin/MobileBulletins.kt", "**/community/MobileCommunityScreen.kt") }
    from(repo.resolve("shared/data/src/ktorMain/kotlin"))
    into(layout.buildDirectory.dir("portable"))
    from(zipTree(rootProject.file(".deps/shapes.jar"))) { include("commonMain/**/*.kt") }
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
        include("**/zyxf/ZyxfApi.kt", "**/zyxf/ZyxfContent.kt", "**/zyxf/ZyxfTransfer.kt",
            "**/zyxf/ZyxfBrowseScreen.kt", "**/zyxf/ZyxfBrowseViewModel.kt", "**/zyxf/ZyxfEntryRows.kt")
    }

    from(repo.resolve("shared/designsystem/src/jvmMain/kotlin")) {
        if (!projectArtwork) exclude("**/JiaoxiaoxiAvatar.jvm.kt")
        exclude("**/SmallestScreenWidth.jvm.kt", "**/LiquidBackground.jvm.kt", "**/Share.jvm.kt", "**/TextFile.jvm.kt", "**/ImageDecode.jvm.kt", "**/HeroImageApi.jvm.kt",
            "**/CouiGlassBarSeam.jvm.kt", "**/Haptics.jvm.kt", "**/Dialer.jvm.kt", "**/KeepScreenOn.jvm.kt",
            "**/SensitiveContent.jvm.kt", "**/PlatformSystemBars.jvm.kt")
    }
    from(repo.resolve("feature/jiaocai/src/jvmMain/kotlin")) {
        include("**/TextbookStrokePrediction.jvm.kt")
    }
    from(repo.resolve("thirdparty/backdrop/src/skikoMain/kotlin"))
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
            check("$key = \"$version\"" in catalog.readLines()) { "Update $artifact source lock" }
            check(MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).toHexString() == digest) {
                "Invalid $artifact sources. Run harmony/tools/sources.sh"
            }
        }
        from(zipTree(archive)) { include("commonMain/**/*.kt", "nativeMain/**/*.kt") }
    }
}

// Use source roots, never JVM/Android artifacts or the desktop serve implementation.
kotlin {
    ohosArm64().also { target ->
        target.compilations.getByName("main").cinterops.create("textbookCharset")
        target.compilations.getByName("main").cinterops.create("snapshotLock")
        target.binaries.sharedLib(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.DEBUG)) {
            baseName = "kn"
            export("org.jetbrains.compose.export:export:$cmp")
        }
    }
    sourceSets {
        commonMain {
            val modules = listOf("shared/model", "shared/designsystem", "shared/network", "shared/navigation",
                "thirdparty/backdrop", "thirdparty/pinyin", "feature/game", "feature/home", "feature/schedule", "feature/agent", "core",
                "feature/campus", "feature/attendance", "feature/account", "feature/score", "feature/webvpn",
                "feature/notice", "feature/lms", "feature/library", "feature/jiaocai", "feature/settings")
            modules.forEach { kotlin.srcDir(repo.resolve("$it/src/commonMain/kotlin")) }
            kotlin.srcDir(repo.resolve("data/src/reportMain/kotlin"))
            kotlin.srcDir(rootProject.file(".deps/icons"))
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("commonMain") })
            kotlin.exclude("**/ui/markdown/GithubMarkdown.kt", "**/ui/markdown/MarkdownText.kt", "**/archive/**")
            kotlin.srcDir(tasks.named("miuixCommon"))
            kotlin.exclude("**/DemoAccountSettings.kt", "**/DemoAccounts.kt")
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
            kotlin.srcDir(syntaxSources.map { it.destinationDir.resolve("nativeMain") })
            kotlin.srcDir(skikoActuals)
            if (projectArtwork) kotlin.exclude("**/Avatar.ohos.kt")
            kotlin.srcDir(tasks.named("miuixOhos"))
            dependencies {
                api("org.jetbrains.compose.export:export:$cmp")
            }
        }
    }
}
