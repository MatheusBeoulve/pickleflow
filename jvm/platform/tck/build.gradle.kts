plugins {
    id("pickleflow.java-conventions")
    `java-library`
}

description = "The configurer contract every Configurer that gives a scope a framework context meets, run as a run " +
    "runs it: what glue finds, scopes one after another, side by side, failing and retried (never published)."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-injection-api"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    api(libs.jakarta.annotation.api)
    api(libs.jspecify)
    implementation(project(":pickleflow-platform-tree"))
    implementation(project(":pickleflow-platform-runtime"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(libs.assertj.core)
}
