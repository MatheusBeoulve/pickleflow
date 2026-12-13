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

// BOM
includeAt("pickleflow-bom", "pickleflow-bom")

// Standalone APIs
includeAt("pickleflow-annotation-api", "pickleflow-annotation-api")
includeAt("pickleflow-expression-api", "pickleflow-expression-api")
includeAt("pickleflow-injection-api", "pickleflow-injection-api")
includeAt("pickleflow-config-api", "pickleflow-config-api")

// Config, expression & injection implementations
includeAt("pickleflow-config-smallrye", "pickleflow-config-parent/pickleflow-config-smallrye")
includeAt("pickleflow-config-spring", "pickleflow-config-parent/pickleflow-config-spring")
includeAt("pickleflow-expression-spel", "pickleflow-expression-parent/pickleflow-expression-spel")
includeAt("pickleflow-injection-guice", "pickleflow-injection-parent/pickleflow-injection-guice")
includeAt("pickleflow-injection-spring", "pickleflow-injection-parent/pickleflow-injection-spring")

// Reporting
includeAt("pickleflow-reporting-api", "pickleflow-reporting-parent/pickleflow-reporting-api")
includeAt("pickleflow-reporting-console", "pickleflow-reporting-parent/pickleflow-reporting-console")
includeAt("pickleflow-reporting-junit-xml", "pickleflow-reporting-parent/pickleflow-reporting-junit-xml")

// Runners
includeAt("pickleflow-runner-core", "pickleflow-runner-parent/pickleflow-runner-core")
includeAt("pickleflow-runner-junit-platform", "pickleflow-runner-parent/pickleflow-runner-junit-platform")

// Starters
includeAt("pickleflow-starter-standalone", "pickleflow-starter-parent/pickleflow-starter-standalone")
includeAt("pickleflow-starter-spring-boot", "pickleflow-starter-parent/pickleflow-starter-spring-boot")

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
includeAt("pickleflow-standalone-it", "pickleflow-it-parent/pickleflow-standalone-it")
includeAt("pickleflow-spring-boot-it", "pickleflow-it-parent/pickleflow-spring-boot-it")
