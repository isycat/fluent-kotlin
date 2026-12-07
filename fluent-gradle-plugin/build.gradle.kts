import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-gradle-plugin`
    kotlin("jvm")
}

apply(from = rootProject.file("gradle/publishing.gradle.kts"))

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    implementation(project(":fluent-codegen"))
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.10")
}

gradlePlugin {
    plugins {
        create("fluent") {
            id = "com.isycat.fluent"
            implementationClass = "com.isycat.fluent.gradle.FluentPlugin"
            displayName = "fluent-kotlin"
            description = "Generates typed Kotlin accessors from Fluent .ftl files, baked or live"
        }
    }
}

// The plugin adds the fluent-core runtime of its own version to the projects it is applied to.
tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("fluent-plugin.properties") { expand("version" to version) }
}

configure<PublishingExtension> {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("fluent-kotlin Gradle plugin")
            description.set("Generates typed Kotlin accessors from Fluent .ftl files, baked or live")
        }
    }
}
