pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "pickleflow"

fun includeAt(name: String, path: String) {
    include(name)
    project(":$name").projectDir = file(path)
}

// Standalone APIs
includeAt("pickleflow-annotation-api", "pickleflow-annotation-api")
includeAt("pickleflow-expression-api", "pickleflow-expression-api")
includeAt("pickleflow-injection-api", "pickleflow-injection-api")
includeAt("pickleflow-config-api", "pickleflow-config-api")

// Gherkin toolkit
includeAt("pickleflow-gherkin-model", "pickleflow-gherkin-parent/pickleflow-gherkin-model")
includeAt("pickleflow-gherkin-api", "pickleflow-gherkin-parent/pickleflow-gherkin-api")
includeAt("pickleflow-gherkin-syntax", "pickleflow-gherkin-parent/pickleflow-gherkin-syntax")
includeAt("pickleflow-gherkin", "pickleflow-gherkin-parent/pickleflow-gherkin")
includeAt("pickleflow-gherkin-jvm", "pickleflow-gherkin-parent/pickleflow-gherkin-jvm")
includeAt("pickleflow-gherkin-wasm", "pickleflow-gherkin-parent/pickleflow-gherkin-wasm")
includeAt("pickleflow-gherkin-wasm-integration-test", "pickleflow-gherkin-parent/pickleflow-gherkin-wasm-integration-test")

// Gherkin dialects
includeAt("pickleflow-gherkin-dialect-es", "pickleflow-gherkin-parent/pickleflow-gherkin-dialects-parent/pickleflow-gherkin-dialect-es")
includeAt("pickleflow-gherkin-dialect-pt", "pickleflow-gherkin-parent/pickleflow-gherkin-dialects-parent/pickleflow-gherkin-dialect-pt")

// Execution & processor
includeAt("pickleflow-platform-api", "pickleflow-platform-api")
includeAt("pickleflow-glue-annotation-api", "pickleflow-glue-annotation-api")
includeAt("pickleflow-processor-api", "pickleflow-processor-api")
includeAt("pickleflow-runtime", "pickleflow-runtime")
includeAt("pickleflow-processor", "pickleflow-processor")

// Editors
includeAt("pickleflow-intellij-gherkin", "pickleflow-editor-parent/pickleflow-intellij/pickleflow-intellij-gherkin")
includeAt("pickleflow-intellij-java", "pickleflow-editor-parent/pickleflow-intellij/pickleflow-intellij-java")

// Integration tests
includeAt("pickleflow-it-fixture-sources", "pickleflow-it-parent/pickleflow-it-fixture-sources")
includeAt("pickleflow-execution-it", "pickleflow-it-parent/pickleflow-execution-it")
