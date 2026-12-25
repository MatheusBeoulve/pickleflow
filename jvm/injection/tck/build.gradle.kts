plugins {
    id("pickleflow.java-conventions")
    `java-library`
}

description = "The injection contract every ObjectContainer meets: lookups, lifetimes, closing and concurrent " +
    "lifetimes, as tests an implementation's own test extends (never published)."

dependencies {
    api(project(":pickleflow-injection-api"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    implementation(libs.assertj.core)
    implementation(libs.jakarta.inject.api)
    implementation(libs.jakarta.annotation.api)
}
