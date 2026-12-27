plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

// Reuse the upstream string generator without configuring the Android or iOS builds.
kotlin.sourceSets.main {
    kotlin.srcDir("../../../build-logic/src/main/kotlin")
    kotlin.include("L10nConventionPlugin.kt")
}
dependencies {
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
}

kotlin.compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
