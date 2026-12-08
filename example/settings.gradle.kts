// Example consumer of fluent-kotlin, built against this repository's own modules (composite build).
// Run with: ./gradlew --project-dir example build
pluginManagement {
    includeBuild("..")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google { content { includeGroupAndSubgroups("androidx") } }
    }
}

includeBuild("..")

rootProject.name = "fluent-example"
