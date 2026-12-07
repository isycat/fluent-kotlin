import com.isycat.fluent.codegen.FluentMode

plugins {
    kotlin("multiplatform") version "2.3.10"
    id("com.isycat.fluent")
}

kotlin {
    jvm()
    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

fluent {
    // Live: every locale embedded, switchable at runtime. Sources in src/fluent/strings/<locale>/.
    bundles.register("strings") {
        packageName.set("example.l10n")
        locale.set("en")
        useIsolating.set(false)
    }
    // Baked: the same messages compiled into code for one locale.
    bundles.register("bakedStrings") {
        packageName.set("example.l10n")
        sourceDir.set(layout.projectDirectory.dir("src/fluent/strings"))
        locale.set("en")
        mode.set(FluentMode.BAKED)
        useIsolating.set(false)
    }
}
