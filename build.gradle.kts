plugins {
    // BUILD TOOLS UPDATE: AGP 8.2.0 -> 8.13.2 (latest of the 8.x line; needs Gradle 8.13 and JDK 17).
    // The 9.x line was not used on purpose: it changes how Kotlin is built in (new project structure), so it is a bigger job.
    id("com.android.application") version "8.13.2" apply false
    // Kotlin compiler plugin only (build tool, not a runtime library). 1.9.22 -> 2.0.21, which supports AGP 8.13 / Gradle 8.13.
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
