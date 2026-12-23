@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        // Google's official Maven Central mirror avoids rate limiting (HTTP 429)
        // from repo.maven.apache.org on shared CI runners.
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "android-build-toolkit"
include(":annotations", ":gradle-plugin")
