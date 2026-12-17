// The Google-hosted mirror of Maven Central is listed BEFORE mavenCentral(). GitHub's build machines
// are sometimes rate-limited by repo.maven.apache.org (HTTP 429 "Too Many Requests"), which fails the
// build even though the code is fine. The mirror has the same files and is rarely limited.
pluginManagement {
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}
rootProject.name = "AnyPlayer"
include(":app")
