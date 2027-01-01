plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

// Reuse the upstream string generator without configuring the Android or iOS builds.
kotlin.sourceSets.main {
    kotlin.srcDir("../../build-logic/src/main/kotlin")
    kotlin.include("GenerateL10nTask.kt", "EmbedJsonTask.kt")
}
