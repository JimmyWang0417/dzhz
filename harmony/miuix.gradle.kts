import java.security.MessageDigest

// The upstream Gradle convention plugins also configure AGP. Consume their portable
// sources (pinned in tools/sources.sh) and use the project's OHOS compiler instead.
fun File.sourceDigest() = MessageDigest.getInstance("SHA-256").digest(readBytes()).toHexString()

fun File.requireMiuixSource(relativePath: String, expectedDigest: String) {
    val source = resolve(relativePath)
    check(source.isFile && source.sourceDigest() == expectedDigest) {
        "Miuix 0.9.5-rc03 compatibility source changed: $relativePath. Review the HarmonyOS adapter."
    }
}

val squircleSources = provider {
    val archive = rootProject.file(".deps/miuix-squircle.jar")
    check(archive.sourceDigest() == "ab1bcfa3b2010d94f536adcacc613fc4a112102d433b765db6210f779962a663") {
        "Unexpected miuix-squircle 0.9.5-rc03 source archive"
    }
    zipTree(archive)
}
val miuixRoot = rootProject.file(".deps/miuix")
val coreModule = "core"
val miuixModules = listOf(coreModule, "material", "icons-symbol", "ui", "preference", "nav", "blur", "glass")
val miuixPackage = "top/yukonga/miuix/kmp"

// OHOS Compose Runtime 1.12.0-0.1.0 exports derivedStateOf but not computedStateOf.
// Alias only these imports so calls, explicit return labels and comments stay upstream.
val computedStateSources = mapOf(
    "glass" to mapOf(
        "glass/GlassBottomSheet.kt" to "8f6b5b8fc7b989b5ffd126f550c6795551f009222121b66e9a7fea182c472cc9",
        "glass/GlassDropdownPopup.kt" to "5ca3085ad21484d27f4eefcf38c2aff6cad8eaaa86656f159e1f1a4376c7b902",
        "glass/GlassIconButton.kt" to "ca6a3f3c81a5afc477984244c54717cc14bcf2fa2ef4afbb2e1d26c427ad9597",
        "glass/GlassNavigationBar.kt" to "eb9670e9fc63610a9d096d6d537b20bd70dddfe71db15fce02e71d7faae15c5f",
        "glass/GlassNavigationBarLayout.kt" to "923a292826ce69a619b99109ec3e4e665be044f772a0886d1cb62e0b0e128b46",
        "glass/GlassNavigationRail.kt" to "e341047282049c3ebc1d75fac409fc64aa06fb0c61fc287e7248a45dbe317bec",
        "glass/GlassPopup.kt" to "9bb07f1d71c6ab168a2c97aee04ed23cf61742c2045ad832129e614469d99668",
        "glass/GlassSearchOverlay.kt" to "38a99913f8919da06b0712578a7b2831366a6d0e04577e3a278ee9a9cfaadf6c",
        "glass/GlassTabRow.kt" to "a4016be63e1089a8f95a8f6de0c82a0cfb15d8434753a0c73a5596ebc6b1773a",
        "glass/GlassTopAppBar.kt" to "09dd2c195d5a5da1338574b58918ffc49e69d4277bf6aa3600a9c492a22c6c74",
        "glass/GlassTransformPopup.kt" to "7bd5440735d5a9d6a2aaa68a76a3838f8969b87a00bf46f0d64f6b17af3c9429",
    ),
    "material" to mapOf(
        "material/TiltLight.kt" to "8b2e621b738b8dde0865e52ffb4241eb23d466f53634f1765ec9588c3b2e9a17",
    ),
    "nav" to mapOf(
        "nav/core/NavDisplay.kt" to "860126fce4fe32480d335423c3b8724a8a21d8eea5733b780c77734a16a1e6c5",
        "nav/runtime/NavPresentation.kt" to "ea4f121e36940d79384feb617bd02985b39be287556ba318be712268ced77274",
    ),
    "ui" to mapOf(
        "basic/BreadcrumbBar.kt" to "0dbb546870770caae5a50c52a30a381644fd4b60b5fb14b6a158c18242e8d1f1",
        "basic/NumberPicker.kt" to "725b34264605cb789aa02c6139f87e556b0d3466a97403375afea6b9680c1704",
        "basic/PullToRefresh.kt" to "e84418af02581c6ed8cd4d97de96739e78c5fb9f5cc1169b9a794a60ed2e0fa2",
        "basic/SearchBar.kt" to "466d926f4d46f65c531495efe83addeacb13ee2a4ca3b6dc1f82584423d9d7fe",
        "basic/Slider.kt" to "b345830cace98c58bd6c93827ac73d635761aaa68e4582e65d83d7e099f821df",
        "basic/TabRow.kt" to "fffb772bb0167a812c5457cbfe2873491eae6d55bc79b1049318f71c53397a6b",
        "basic/TextField.kt" to "980413a69a8fbcb6b09cfd4f85772e4d0dd40bef2d31cc23270fc2155272aea9",
        "basic/TopAppBar.kt" to "262f4b003796e69950a5d4a5ad22f3ca22bebbbb0ab732625c7abaf40c92702b",
        "layout/BottomSheetContentLayout.kt" to "2a1cce181bfa720dc32f84dd0f275ed0c69ea3de110d09b9e4eeebbebd3057c6",
        "layout/DialogContentLayout.kt" to "bc8857bc0df97fb0d5dd77f0c19165ef3dd4a7b39db72ee1984b002890b97dff",
    ),
)
val kolor = configurations.create("miuixKolor") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    add("commonMainImplementation", "org.jetbrains.androidx.navigationevent:navigationevent-compose:1.12.0-0.1.0")
    add("commonMainImplementation", "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0-0.1.0")
    add(kolor.name, "com.materialkolor:material-color-utilities:6.1.0:sources@jar")
}

tasks.register<Sync>("miuixCommon") {
    inputs.file(rootProject.file("miuix.gradle.kts"))
    into(layout.buildDirectory.dir("generated/miuix/common"))
    from(squircleSources) { include("commonMain/**/*.kt") }
    doFirst {
        for ((module, sources) in computedStateSources) {
            for ((path, digest) in sources) {
                miuixRoot.requireMiuixSource("miuix-$module/src/commonMain/kotlin/$miuixPackage/$path", digest)
            }
        }
        miuixRoot.requireMiuixSource(
            "miuix-$coreModule/src/commonMain/kotlin/$miuixPackage/utils/Utils.kt",
            "90e863d7b8b52c34dc975f5a8db5fd40dfc953c688c204489a6154d7e012e621",
        )
    }
    // Dialogs, popups and sheets are in miuix-ui/window. The separate miuix-window
    // module styles desktop title bars through JNA and has no common source set.
    for (module in miuixModules) {
        from(miuixRoot.resolve("miuix-$module/src/commonMain/kotlin")) {
            include("**/*.kt")
            for (path in computedStateSources[module].orEmpty().keys) {
                filesMatching("$miuixPackage/$path") {
                    filter { line: String ->
                        if (line == "import androidx.compose.runtime.computedStateOf") {
                            "import androidx.compose.runtime.derivedStateOf as computedStateOf"
                        } else line
                    }
                }
            }
            if (module == coreModule) {
                // Miuix.ohos.kt returns this value from the platform actual.
                filesMatching("$miuixPackage/utils/Utils.kt") {
                    filter { line: String -> if (line == "    Android,") "    Android,\n    HarmonyOS," else line }
                }
            }
            if (module == "ui") {
                // OHOS Compose animation 1.12.0-0.1.0 has the same enter/exit API without capture.
                // SearchBar.kt is already pinned above for its runtime import.
                filesMatching("$miuixPackage/basic/SearchBar.kt") {
                    filter { line: String ->
                        if (line == "import androidx.compose.animation.CapturedAnimatedVisibility") {
                            "import androidx.compose.animation.AnimatedVisibility as CapturedAnimatedVisibility"
                        } else line
                    }
                }
            }
        }
    }
    // No OHOS artifact is published for MaterialKolor. Compile its common algorithms
    // and use Kotlin data classes in place of the Poko compiler plugin.
    from(provider {
        val archive = kolor.singleFile
        check(archive.sourceDigest() == "ab1118cf96022aa0f4d4b8be5a3708df04712a1e9a01b15f824ddb9ae753b180") {
            "Unexpected material-color-utilities 6.1.0 source archive"
        }
        zipTree(archive)
    }) {
        include("commonMain/**/*.kt", "META-INF/LICENSE-*")
        // The archive digest above pins the five Poko users and their constructors.
        val pokoClasses = mapOf(
            "commonMain/dynamiccolor/DynamicColor.kt" to "data",
            "commonMain/dynamiccolor/ToneDeltaPair.kt" to "data",
            "commonMain/hct/Cam16.kt" to "@ConsistentCopyVisibility data",
            "commonMain/hct/ViewingConditions.kt" to "@ConsistentCopyVisibility data",
            "commonMain/palettes/CorePalettes.kt" to "data",
        )
        for ((path, modifier) in pokoClasses) {
            filesMatching(path) {
                filter { line: String ->
                    when (line) {
                        "import dev.drewhamilton.poko.Poko" -> ""
                        "@Poko" -> modifier
                        else -> line
                    }
                }
            }
        }
        filesMatching("commonMain/dynamiccolor/DynamicColor.kt") {
            // The data class generates the same copy parameters and defaults.
            var inExplicitCopy = false
            filter { line: String ->
                when {
                    line == "  internal fun copy(" -> {
                        inExplicitCopy = true
                        ""
                    }
                    inExplicitCopy -> {
                        if (line == "  )") inExplicitCopy = false
                        ""
                    }
                    else -> line
                }
            }
        }
        filesMatching("commonMain/hct/ViewingConditions.kt") {
            // Preserve Poko.ReadArrayContent equality in the generated data class.
            filter { line: String ->
                when (line) {
                    "  @Poko.ReadArrayContent internal val rgbD: DoubleArray," ->
                        "  internal val rgbD: List<Double>,"
                    "      return ViewingConditions(n, aw, nbb, ncb, c, nc, rgbD, fl, fl.pow(0.25), z)" ->
                        "      return ViewingConditions(n, aw, nbb, ncb, c, nc, rgbD.toList(), fl, fl.pow(0.25), z)"
                    else -> line
                }
            }
        }
    }
}

tasks.register<Sync>("miuixOhos") {
    inputs.file(rootProject.file("miuix.gradle.kts"))
    into(layout.buildDirectory.dir("generated/miuix/ohos"))
    from(squircleSources) { include("skikoMain/**/*.kt") }
    doFirst {
        miuixRoot.requireMiuixSource(
            "miuix-$coreModule/src/skikoMain/kotlin/$miuixPackage/utils/Utils.skiko.kt",
            "895965ddccb8ba61e178233f06129604e135bd3d439aa82fd986963e2f90f14b",
        )
        miuixRoot.requireMiuixSource(
            "miuix-nav/src/skikoMain/kotlin/$miuixPackage/nav/core/NavSystemCornerRadius.skiko.kt",
            "be4d6e312caf1c813bce7430f6ecf0d5499f7831ff24e81ea220f99b0c36e479",
        )
        miuixRoot.requireMiuixSource(
            "miuix-blur/src/skikoMain/kotlin/$miuixPackage/blur/internal/RenderEffectCompat.skiko.kt",
            "ae0140d47e5712363e4b210601017d0ead7d1076abd16f0f220526a318d55bb9",
        )
        miuixRoot.requireMiuixSource(
            "miuix-ui/src/iosMain/kotlin/$miuixPackage/utils/PagerNonTouchScroll.ios.kt",
            "c4e2405287f3050722a56c517ab597408378f5ed811f906e84273a132df6b920",
        )
    }
    for (module in miuixModules) {
        from(miuixRoot.resolve("miuix-$module/src/skikoMain/kotlin")) {
            if (module == coreModule) {
                // OHOS Kotlin requires the actual getter to carry the expect getter annotation.
                // Also wire LocalSystemCornerRadiusPx into getRoundedCorner() without touching shared app sources.
                filesMatching("$miuixPackage/utils/Utils.skiko.kt") {
                    filter { line: String ->
                        when (line) {
                            "import androidx.compose.runtime.Composable" ->
                                "$line\nimport androidx.compose.runtime.compositionLocalOf\nimport androidx.compose.ui.platform.LocalDensity"
                            "actual val hasPathColorFilterBug: Boolean = false" ->
                                "@get:androidx.annotation.RestrictTo(androidx.annotation.RestrictTo.Scope.LIBRARY_GROUP)\n$line\nval LocalSystemCornerRadiusPx = compositionLocalOf { 0f }"
                            "actual fun getRoundedCorner(): Dp = 0.dp" ->
                                "actual fun getRoundedCorner(): Dp = with(LocalDensity.current) { LocalSystemCornerRadiusPx.current.coerceAtLeast(0f).toDp() }"
                            else -> line
                        }
                    }
                }
            }
            if (module == "nav") {
                filesMatching("$miuixPackage/nav/core/NavSystemCornerRadius.skiko.kt") {
                    filter { line: String ->
                        if (line == "actual fun rememberNavSystemCornerRadius(): Dp = 0.dp") {
                            "actual fun rememberNavSystemCornerRadius(): Dp = top.yukonga.miuix.kmp.utils.getRoundedCorner()"
                        } else line
                    }
                }
            }
            if (module == "blur") {
                // Skiko 0.150.1 does not expose localClipBounds. Let Skia clip non-empty tiles.
                filesMatching("$miuixPackage/blur/internal/RenderEffectCompat.skiko.kt") {
                    filter { line: String ->
                        when (line) {
                            "import androidx.compose.ui.graphics.skiaCanvas",
                            "    val clip = skiaCanvas.localClipBounds" -> ""
                            "    return clip.isEmpty || bounds.right <= clip.left || bounds.bottom <= clip.top || bounds.left >= clip.right || bounds.top >= clip.bottom" ->
                                "    return bounds.isEmpty"
                            else -> line
                        }
                    }
                }
            }
        }
    }
    // Compose-only pan and mouse-wheel handling shared with the upstream mobile target.
    from(miuixRoot.resolve("miuix-ui/src/iosMain/kotlin")) {
        include("$miuixPackage/utils/PagerNonTouchScroll.ios.kt")
    }
}
