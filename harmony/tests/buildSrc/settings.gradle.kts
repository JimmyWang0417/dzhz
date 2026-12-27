// Match the Kotlin version used to compile the shared build-logic plugin.
val kotlinVersion = Regex("""(?m)^kotlin\s*=\s*"([^"]+)"""")
    .find(file("../../../gradle/libs.versions.toml").readText())!!.groupValues[1]
gradle.rootProject {
    buildscript.configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") useVersion(kotlinVersion)
        }
    }
}
