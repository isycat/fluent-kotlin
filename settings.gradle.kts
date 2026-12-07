pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "fluent-kotlin"

include("fluent-core")
include("fluent-codegen")
include("fluent-gradle-plugin")
