import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    `java-library`
}

description = "The configuration contract every Configuration meets: absent keys, conversions, failures and lists, " +
    "as tests an implementation's own test extends (never published)."

dependencies {
    api(project(":pickleflow-config-api"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    implementation(libs.assertj.core)
}

// The kit is test code, compiled as the conventions compile tests: no NullAway, as its tests pass null on purpose.
tasks.named<JavaCompile>("compileJava") {
    options.errorprone {
        disable("NullAway")
    }
}
