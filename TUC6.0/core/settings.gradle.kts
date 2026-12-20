// Lets the pure Kotlin brain build and test alone, without an Android SDK: gradle -p core test
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0"
    }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "tuc6-core"
