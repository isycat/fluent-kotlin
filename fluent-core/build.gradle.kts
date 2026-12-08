import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
}

apply(from = rootProject.file("gradle/publishing.gradle.kts"))

val withNative = (findProperty("fluent.native") as String?)?.toBoolean() ?: true

kotlin {
    explicitApi()

    // The public API is recorded in api/ (from the JVM target: all of it is common code); `check` fails when it
    // changes until `./gradlew updateLegacyAbi` records the change on purpose.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        enabled.set(true)
        klib { enabled.set(false) }
    }

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }
    // Tests run on Node; browser test runs would need Karma and a headless browser for the same code.
    js {
        browser { testTask { enabled = false } }
        nodejs()
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser { testTask { enabled = false } }
        nodejs()
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmWasi {
        nodejs()
    }
    if (withNative) {
        linuxX64()
        linuxArm64()
        mingwX64()
        macosX64()
        macosArm64()
        iosArm64()
        iosX64()
        iosSimulatorArm64()
        tvosArm64()
        tvosSimulatorArm64()
        watchosArm64()
        watchosSimulatorArm64()
        androidNativeArm64()
        androidNativeX64()
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

configure<PublishingExtension> {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("fluent-kotlin core")
            description.set("Project Fluent (.ftl) parser, runtime and plural rules for Kotlin Multiplatform")
        }
    }
}

tasks.named("check") { dependsOn("checkLegacyAbi") }
