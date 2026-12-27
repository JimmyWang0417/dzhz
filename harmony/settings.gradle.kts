pluginManagement {
    repositories {
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        // ui-deps.sh builds these artifacts locally for both OHOS ABIs.
        exclusiveContent {
            forRepository { maven { url = uri(".deps/team-maven") } }
            filter { includeGroup("io.github.xjtu-dzhz") }
        }
        mavenCentral()
    }
}
rootProject.name = "dzhz"
include(":client")
