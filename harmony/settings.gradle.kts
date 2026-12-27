pluginManagement {
    repositories {
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        maven { url = uri(".deps/team-maven"); content { includeGroup("io.github.xjtu-dzhz") } }
        mavenCentral()
    }
}
rootProject.name = "dzhz"
include(":client")
