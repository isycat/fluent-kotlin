plugins {
    kotlin("multiplatform") version "2.3.10" apply false
    kotlin("jvm") version "2.3.10" apply false
}

allprojects {
    group = "com.isycat"
    // No -Pversion: a SNAPSHOT, never a release-looking version.
    version = (findProperty("version") as String?)?.takeIf { it != "unspecified" } ?: "0.1.0-SNAPSHOT"
}
