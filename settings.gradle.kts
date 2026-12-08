pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // androidx.compose.runtime, which fluent-compose's Compose Multiplatform runtime depends on.
        google { content { includeGroupAndSubgroups("androidx") } }
    }
}

rootProject.name = "fluent-kotlin"

include("fluent-core")
include("fluent-compose")
include("fluent-codegen")
include("fluent-gradle-plugin")
