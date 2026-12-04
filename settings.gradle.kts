pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // This CSV release is a standalone JAR. Use the Central mirror for cold CI caches.
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            content { includeVersion("org.apache.commons", "commons-csv", "1.10.0") }
            metadataSources { artifact() }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "FFF"
include(":app")

