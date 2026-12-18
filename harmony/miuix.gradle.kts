import java.security.MessageDigest

// The upstream Gradle convention plugins also configure AGP. Consume their portable
// sources (pinned in tools/sources.sh) and use the project's OHOS compiler instead.
val squircleSources = provider {
    val archive = rootProject.file(".deps/miuix-squircle.jar")
    val digest = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
    check(digest == "ab1bcfa3b2010d94f536adcacc613fc4a112102d433b765db6210f779962a663") {
        "Unexpected miuix-squircle 0.9.5-rc03 source archive"
    }
    zipTree(archive)
}
val miuixRoot = rootProject.file(".deps/miuix")
val miuixModules = listOf("core", "material", "icons-symbol", "ui", "preference", "nav", "blur", "glass")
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
    // Dialogs, popups and sheets are in miuix-ui/window. The separate miuix-window
    // module styles desktop title bars through JNA and has no common source set.
    for (module in miuixModules) {
        from(miuixRoot.resolve("miuix-$module/src/commonMain/kotlin")) {
            include("**/*.kt")
            filesMatching("**/*.kt") {
                filter { line: String -> line.replace("computedStateOf", "derivedStateOf") }
            }
            filesMatching("**/utils/Utils.kt") {
                filter { line: String -> if (line == "    Android,") "    Android, HarmonyOS," else line }
            }
            filesMatching("**/basic/SearchBar.kt") {
                // OHOS Compose has the regular enter and exit transitions, without capture.
                filter { line: String -> line.replace("import androidx.compose.animation.CapturedAnimatedVisibility",
                    "import androidx.compose.animation.AnimatedVisibility as CapturedAnimatedVisibility") }
            }
        }
    }
    // No OHOS artifact is published for MaterialKolor. Compile its common algorithms
    // and use Kotlin data classes in place of the Poko compiler plugin.
    from(provider {
        val archive = kolor.singleFile
        val digest = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        check(digest == "ab1118cf96022aa0f4d4b8be5a3708df04712a1e9a01b15f824ddb9ae753b180") {
            "Unexpected material-color-utilities 6.1.0 source archive"
        }
        zipTree(archive)
    }) {
        include("commonMain/**/*.kt", "META-INF/LICENSE-*")
        filesMatching("**/*.kt") {
            val dataModifier = when (name) {
                "Cam16.kt", "ViewingConditions.kt" -> "@ConsistentCopyVisibility data"
                else -> "data"
            }
            filter { line: String ->
                when (line) {
                    "import dev.drewhamilton.poko.Poko" -> ""
                    "@Poko" -> dataModifier
                    "  internal fun copy(" -> "  internal fun copyDynamicColor("
                    else -> line
                        .replace("@Poko.ReadArrayContent internal val rgbD: DoubleArray", "internal val rgbD: List<Double>")
                        .replace("nc, rgbD, fl,", "nc, rgbD.toList(), fl,")
                }
            }
        }
    }
}

tasks.register<Sync>("miuixOhos") {
    inputs.file(rootProject.file("miuix.gradle.kts"))
    into(layout.buildDirectory.dir("generated/miuix/ohos"))
    from(squircleSources) { include("skikoMain/**/*.kt") }
    for (module in miuixModules) {
        from(miuixRoot.resolve("miuix-$module/src/skikoMain/kotlin")) {
            filesMatching("**/Utils.skiko.kt") {
                filter { line: String ->
                    if (line.startsWith("actual val hasPathColorFilterBug")) {
                        "@get:androidx.annotation.RestrictTo(androidx.annotation.RestrictTo.Scope.LIBRARY_GROUP) $line"
                    } else line
                }
            }
            filesMatching("**/RenderEffectCompat.skiko.kt") {
                // Skiko 0.150 does not expose clip bounds. Keep all non-empty tiles and
                // let Skia clip the draw instead of incorrectly discarding visible tiles.
                filter { line: String ->
                    when {
                        line.contains("val clip = skiaCanvas.localClipBounds") -> ""
                        line.contains("return clip.isEmpty ||") -> "    return bounds.isEmpty"
                        else -> line
                    }
                }
            }
        }
    }
    // Compose-only pan and mouse-wheel handling shared with the upstream mobile target.
    from(miuixRoot.resolve("miuix-ui/src/iosMain/kotlin")) {
        include("**/PagerNonTouchScroll.ios.kt")
    }
}
