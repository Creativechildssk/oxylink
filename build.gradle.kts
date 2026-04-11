// Root Gradle config for Precious Android app
plugins {
    // Versions declared in settings.gradle.kts pluginManagement
    id("com.android.application") apply false
    id("org.jetbrains.kotlin.android") apply false
}

// Central versions for libraries that are not in Compose BOM
ext["versionCameraX"] = "1.3.4"
ext["versionActivityCompose"] = "1.9.2"
ext["versionRoom"] = "2.6.1"

repositories {
    google()
    mavenCentral()
}
