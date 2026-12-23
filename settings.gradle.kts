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
includeAt("pickleflow-bom", "bom")

// Core
includeAt("pickleflow-annotation-api", "core/annotation-api")
includeAt("pickleflow-platform-api", "core/platform-api")
includeAt("pickleflow-glue-annotation-api", "core/glue-annotation-api")
includeAt("pickleflow-glue-model-api", "core/glue-model-api")
includeAt("pickleflow-glue-rules", "core/glue-rules")
includeAt("pickleflow-glue-tck", "core/glue-tck")
includeAt("pickleflow-runtime", "core/runtime")

// Indexer & Cucumber SPI
includeAt("pickleflow-indexer-api", "core/indexer-api")
includeAt("pickleflow-indexer", "indexer")
includeAt("pickleflow-cucumber-dialect", "cucumber/dialect")
includeAt("pickleflow-cucumber", "cucumber")

// Build tool plugins
includeAt("pickleflow-gradle-plugin", "plugins/gradle")
includeAt("pickleflow-maven-plugin", "plugins/maven")

// Gherkin toolkit & dialects
includeAt("pickleflow-gherkin-model", "gherkin/model")
includeAt("pickleflow-gherkin-api", "gherkin/api")
includeAt("pickleflow-gherkin-syntax", "gherkin/syntax")
includeAt("pickleflow-gherkin", "gherkin/core")
includeAt("pickleflow-gherkin-jvm", "gherkin/jvm")
includeAt("pickleflow-gherkin-wasm", "gherkin/wasm")
includeAt("pickleflow-gherkin-wasm-integration-test", "gherkin/wasm-integration-test")
includeAt("pickleflow-gherkin-dialect-es", "gherkin/dialects/es")
includeAt("pickleflow-gherkin-dialect-pt", "gherkin/dialects/pt")

// Config
includeAt("pickleflow-config-api", "config/api")
includeAt("pickleflow-config-smallrye", "config/smallrye")
includeAt("pickleflow-config-spring", "config/spring")
includeAt("pickleflow-config-micronaut", "config/micronaut")

// Injection
includeAt("pickleflow-injection-api", "injection/api")
includeAt("pickleflow-injection-guice", "injection/guice")
includeAt("pickleflow-injection-spring", "injection/spring")
includeAt("pickleflow-injection-micronaut", "injection/micronaut")

// Reporting
includeAt("pickleflow-reporting-api", "reporting/api")
includeAt("pickleflow-reporting-console", "reporting/console")
includeAt("pickleflow-reporting-junit-xml", "reporting/junit-xml")
includeAt("pickleflow-reporting-results", "reporting/results")
includeAt("pickleflow-reporting-teamcity", "reporting/teamcity")
includeAt("pickleflow-reporting-events", "reporting/events")

// Runners
includeAt("pickleflow-runner-core", "runners/core")
includeAt("pickleflow-runner-junit5", "runners/junit5")
includeAt("pickleflow-runner-testng", "runners/testng")

// Starters
includeAt("pickleflow-starter-standalone-core", "starters/standalone-core")
includeAt("pickleflow-starter-standalone", "starters/standalone")
includeAt("pickleflow-starter-standalone-testng", "starters/standalone-testng")
includeAt("pickleflow-starter-spring-boot-core", "starters/spring-boot-core")
includeAt("pickleflow-starter-spring-boot", "starters/spring-boot")
includeAt("pickleflow-starter-spring-boot-testng", "starters/spring-boot-testng")
includeAt("pickleflow-starter-spring-boot-test", "starters/spring-boot-test")
includeAt("pickleflow-starter-micronaut-core", "starters/micronaut-core")
includeAt("pickleflow-starter-micronaut", "starters/micronaut")

// Interchange formats between producers, runners and tools
includeAt("pickleflow-interchange", "interchange")

// CLI
includeAt("pickleflow-cli", "cli")

// Editors
includeAt("pickleflow-intellij-gherkin", "editors/intellij/gherkin")
includeAt("pickleflow-intellij-java", "editors/intellij/java")

// Integration tests
includeAt("pickleflow-it-fixture-sources", "integration-tests/fixture-sources")
includeAt("pickleflow-bookstore-testkit-it", "integration-tests/bookstore-testkit")
includeAt("pickleflow-execution-it", "integration-tests/execution")
includeAt("pickleflow-standalone-it", "integration-tests/standalone")
includeAt("pickleflow-spring-boot-it", "integration-tests/spring-boot")
includeAt("pickleflow-micronaut-it", "integration-tests/micronaut")
includeAt("pickleflow-consumer-it", "integration-tests/consumer")
includeAt("pickleflow-polyglot-java-it", "integration-tests/polyglot-java")
includeAt("pickleflow-polyglot-kotlin-it", "integration-tests/polyglot-kotlin")
includeAt("pickleflow-polyglot-groovy-it", "integration-tests/polyglot-groovy")
includeAt("pickleflow-polyglot-mixed-it", "integration-tests/polyglot-mixed")

// Website & documentation generator
includeAt("pickleflow-website", "website")
