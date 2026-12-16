plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Compile the production parsers and original model against JVM actuals, without the SDK or AGP.
val campusSources = tasks.register<Sync>("campusSources") {
    from("../client/src/commonMain/kotlin") { include("AssetChunks.kt", "Campus.kt", "PhoneSession.kt") }
    from("../client/src/ohosMain/kotlin") { include("OaParser.kt") }
    from("../../feature/schedule/src/commonMain/kotlin") { include("**/ScheduleExport.kt") }
    into(layout.buildDirectory.dir("campusSources"))
}

kotlin {
    jvmToolchain(21)
    jvm()
    sourceSets {
        commonMain {
            kotlin.srcDir("../../shared/model/src/commonMain/kotlin")
            kotlin.srcDir("../../thirdparty/pinyin/src/commonMain/kotlin")
            kotlin.exclude("**/demo/**")
            kotlin.srcDir(campusSources)
            dependencies {
                implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
            }
        }
        jvmMain {
            kotlin.srcDir("../../shared/model/src/jvmMain/kotlin")
            dependencies { implementation(libs.zxing.core) }
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("xjtu.toolbox.keyValueRoot", layout.buildDirectory.dir("preferences").get().asFile.absolutePath)
}
