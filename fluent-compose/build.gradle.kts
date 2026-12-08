import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
}

apply(from = rootProject.file("gradle/publishing.gradle.kts"))

val withNative = (findProperty("fluent.native") as String?)?.toBoolean() ?: true

// Every target of fluent-core that Compose's runtime is published for (it has no wasmWasi or Android native).
kotlin {
    explicitApi()

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }
    js {
        browser { testTask { enabled = false } }
        nodejs()
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser { testTask { enabled = false } }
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
    }

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        enabled.set(true)
        klib { enabled.set(false) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":fluent-core"))
            // Snapshot state only: no @Composable code here, so no Compose compiler plugin. Consumers get
            // whichever newer runtime their Compose version brings.
            api("org.jetbrains.compose.runtime:runtime:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

tasks.named("check") { dependsOn("checkLegacyAbi") }

configure<PublishingExtension> {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("fluent-kotlin compose")
            description.set("Compose snapshot state for the current language's Fluent strings")
        }
    }
}
