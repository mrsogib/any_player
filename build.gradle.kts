plugins {
    id("com.android.application") version "8.2.0" apply false
    // Kotlin compiler plugin only (build tool, not a runtime library). 1.9.22 matches AGP 8.2.0 / Gradle 8.4.
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
}
