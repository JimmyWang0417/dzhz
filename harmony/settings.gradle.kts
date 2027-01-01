pluginManagement {
    repositories {
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        // Resolve the pinned OHOS artifacts before contacting the remote CPF repository.
        maven {
            url = uri(".deps/team-maven")
            content {
                includeGroup("io.github.xjtu-dzhz")
                includeGroup("io.github.jimmywang0417")
            }
        }
        maven("https://maven.eazytec-cloud.com/nexus/repository/maven-public/")
        mavenCentral()
    }
}
rootProject.name = "dzhz"
include(":client")
