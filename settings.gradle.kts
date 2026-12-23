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

/**
 * What a module is, and so what it may depend on: VerifyModuleBoundariesTask checks each dependency against it.
 */
enum class Layer(val publishedByDefault: Boolean) {
    /** Types and formats others implement or read: depends on contracts only. */
    CONTRACT(true),
    /** An implementation PickleFlow itself builds on: contracts and libraries. */
    LIBRARY(true),
    /** One contract implemented over a third-party framework (Spring, Guice, SmallRye, a report format): contracts. */
    ADAPTER(true),
    /** Runs specifications on a test framework: contracts, libraries and runners. */
    RUNNER(true),
    /** Wires a stack together for users: anything but tools, test kits and tests. */
    STARTER(true),
    /** Something people run: a CLI, a build-tool plugin, an IDE plugin. Published only when it says so. */
    TOOL(true),
    /** A kit that other modules' tests pass: contracts and libraries. */
    TEST_KIT(false),
    /** Tests across modules; never published. */
    INTEGRATION_TEST(false),
    /** The bill of materials: generated from the published modules. */
    BOM(true),
    /** The website and documentation generator. */
    SITE(false)
}

// project path -> layer, and the published project paths in this file's order: read by build-logic, the BOM, the
// root build and the consumer integration test, so no list of modules is kept anywhere else.
val moduleLayers = linkedMapOf<String, String>()
val publishedModules = mutableListOf<String>()

fun module(name: String, path: String, layer: Layer, published: Boolean = layer.publishedByDefault) {
    include(name)
    project(":$name").projectDir = file(path)
    moduleLayers[":$name"] = layer.name
    if (published) {
        publishedModules += ":$name"
    }
}

gradle.beforeProject {
    extensions.extraProperties["pickleflow.moduleLayers"] = moduleLayers
    extensions.extraProperties["pickleflow.publishedModules"] = publishedModules
}

// BOM
module("pickleflow-bom", "bom", Layer.BOM)

// Core
module("pickleflow-annotation-api", "core/annotation-api", Layer.CONTRACT)
module("pickleflow-gherkin-annotation-api", "core/gherkin-annotation-api", Layer.CONTRACT)
module("pickleflow-platform-api", "core/platform-api", Layer.CONTRACT)
module("pickleflow-glue-annotation-api", "core/glue-annotation-api", Layer.CONTRACT)
module("pickleflow-glue-model-api", "core/glue-model-api", Layer.CONTRACT)
module("pickleflow-glue-rules", "core/glue-rules", Layer.LIBRARY)
module("pickleflow-glue-tck", "core/glue-tck", Layer.TEST_KIT)
module("pickleflow-platform-tree", "core/platform-tree", Layer.LIBRARY)
module("pickleflow-runtime", "core/runtime", Layer.LIBRARY)

// Indexer & Cucumber SPI
module("pickleflow-indexer-api", "core/indexer-api", Layer.CONTRACT)
module("pickleflow-indexer", "indexer", Layer.LIBRARY)
module("pickleflow-cucumber-dialect", "cucumber/dialect", Layer.LIBRARY)
module("pickleflow-cucumber", "cucumber", Layer.LIBRARY)

// Build tool plugins
module("pickleflow-gradle-plugin", "plugins/gradle", Layer.TOOL)
module("pickleflow-maven-plugin", "plugins/maven", Layer.TOOL)

// Gherkin toolkit & dialects
module("pickleflow-gherkin-model", "gherkin/model", Layer.CONTRACT)
module("pickleflow-gherkin-api", "gherkin/api", Layer.CONTRACT)
module("pickleflow-gherkin-syntax", "gherkin/syntax", Layer.LIBRARY)
module("pickleflow-gherkin", "gherkin/core", Layer.LIBRARY)
module("pickleflow-gherkin-classpath", "gherkin/classpath", Layer.LIBRARY)
module("pickleflow-gherkin-interchange", "gherkin/interchange", Layer.LIBRARY)
module("pickleflow-gherkin-jvm", "gherkin/jvm", Layer.LIBRARY)
module("pickleflow-gherkin-wasm", "gherkin/wasm", Layer.LIBRARY)
module("pickleflow-gherkin-wasm-integration-test", "gherkin/wasm-integration-test", Layer.INTEGRATION_TEST)
module("pickleflow-gherkin-dialect-es", "gherkin/dialects/es", Layer.LIBRARY)
module("pickleflow-gherkin-dialect-pt", "gherkin/dialects/pt", Layer.LIBRARY)

// Config
module("pickleflow-config-api", "config/api", Layer.CONTRACT)
module("pickleflow-config-smallrye", "config/smallrye", Layer.ADAPTER)
module("pickleflow-config-spring", "config/spring", Layer.ADAPTER)
module("pickleflow-config-micronaut", "config/micronaut", Layer.ADAPTER)

// Injection
module("pickleflow-injection-api", "injection/api", Layer.CONTRACT)
module("pickleflow-injection-guice", "injection/guice", Layer.ADAPTER)
module("pickleflow-injection-spring", "injection/spring", Layer.ADAPTER)
module("pickleflow-injection-micronaut", "injection/micronaut", Layer.ADAPTER)

// Reporting
module("pickleflow-reporting-api", "reporting/api", Layer.CONTRACT)
module("pickleflow-reporting-console", "reporting/console", Layer.ADAPTER)
module("pickleflow-reporting-junit-xml", "reporting/junit-xml", Layer.ADAPTER)
module("pickleflow-reporting-results", "reporting/results", Layer.ADAPTER)
module("pickleflow-reporting-teamcity", "reporting/teamcity", Layer.ADAPTER)
module("pickleflow-reporting-events", "reporting/events", Layer.ADAPTER)

// Runners
module("pickleflow-runner-core", "runners/core", Layer.RUNNER)
module("pickleflow-runner-junit5", "runners/junit5", Layer.RUNNER)
module("pickleflow-runner-testng", "runners/testng", Layer.RUNNER)

// Starters
module("pickleflow-starter-standalone-core", "starters/standalone-core", Layer.STARTER)
module("pickleflow-starter-standalone", "starters/standalone", Layer.STARTER)
module("pickleflow-starter-standalone-testng", "starters/standalone-testng", Layer.STARTER)
module("pickleflow-starter-spring-boot-core", "starters/spring-boot-core", Layer.STARTER)
module("pickleflow-starter-spring-boot", "starters/spring-boot", Layer.STARTER)
module("pickleflow-starter-spring-boot-testng", "starters/spring-boot-testng", Layer.STARTER)
module("pickleflow-starter-spring-boot-test", "starters/spring-boot-test", Layer.STARTER)
module("pickleflow-starter-micronaut-core", "starters/micronaut-core", Layer.STARTER)
module("pickleflow-starter-micronaut", "starters/micronaut", Layer.STARTER)

// Interchange formats between producers, runners and tools
module("pickleflow-interchange", "interchange", Layer.CONTRACT)

// CLI
module("pickleflow-cli", "cli", Layer.TOOL)

// Editors
module("pickleflow-intellij-gherkin", "editors/intellij/gherkin", Layer.TOOL, published = false)
module("pickleflow-intellij-java", "editors/intellij/java", Layer.TOOL, published = false)

// Integration tests
module("pickleflow-it-fixture-sources", "integration-tests/fixture-sources", Layer.INTEGRATION_TEST)
module("pickleflow-bookstore-testkit-it", "integration-tests/bookstore-testkit", Layer.INTEGRATION_TEST)
module("pickleflow-execution-it", "integration-tests/execution", Layer.INTEGRATION_TEST)
module("pickleflow-standalone-it", "integration-tests/standalone", Layer.INTEGRATION_TEST)
module("pickleflow-spring-boot-it", "integration-tests/spring-boot", Layer.INTEGRATION_TEST)
module("pickleflow-micronaut-it", "integration-tests/micronaut", Layer.INTEGRATION_TEST)
module("pickleflow-consumer-it", "integration-tests/consumer", Layer.INTEGRATION_TEST)
module("pickleflow-polyglot-java-it", "integration-tests/polyglot-java", Layer.INTEGRATION_TEST)
module("pickleflow-polyglot-kotlin-it", "integration-tests/polyglot-kotlin", Layer.INTEGRATION_TEST)
module("pickleflow-polyglot-groovy-it", "integration-tests/polyglot-groovy", Layer.INTEGRATION_TEST)
module("pickleflow-polyglot-mixed-it", "integration-tests/polyglot-mixed", Layer.INTEGRATION_TEST)

// Website & documentation generator
module("pickleflow-website", "website", Layer.SITE)
