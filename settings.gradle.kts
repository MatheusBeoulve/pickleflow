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
    /** One contract implemented over a third-party framework (Spring, Guice, SmallRye, Micronaut): contracts. */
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

/** Folders that group modules without naming them: a host's, the tools', the integration tests'. */
val groupingFolders = setOf("jvm", "tools", "integration-tests")

/**
 * A module's name, from its path: `pickleflow-` and the path's folders joined with `-`, leaving out the grouping
 * folders and a last `core`; an integration test's ends with `-it`. So `jvm/platform/runtime` is
 * `pickleflow-platform-runtime`, `jvm/starter/standalone/core` is `pickleflow-starter-standalone` and
 * `jvm/integration-tests/execution` is `pickleflow-execution-it`.
 */
fun moduleName(path: String, layer: Layer): String {
    val folders = path.split('/').filter { it !in groupingFolders }
    val named = if (folders.size > 1 && folders.last() == "core") folders.dropLast(1) else folders
    val suffix = if (layer == Layer.INTEGRATION_TEST) "-it" else ""
    return "pickleflow-" + named.joinToString("-") + suffix
}

fun module(path: String, layer: Layer, published: Boolean = layer.publishedByDefault) {
    val name = moduleName(path, layer)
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
module("bom", Layer.BOM)

// ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
// Language-neutral: what knows no host language, the one a user's glue is written in
// ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

// Interchange formats between producers, runners and tools
module("interchange", Layer.CONTRACT)

// Gherkin toolkit and dialects
module("gherkin/model", Layer.CONTRACT)
module("gherkin/api", Layer.CONTRACT)
module("gherkin/syntax", Layer.LIBRARY)
module("gherkin/core", Layer.LIBRARY)
module("gherkin/interchange", Layer.LIBRARY)
module("gherkin/wasm", Layer.LIBRARY)
module("gherkin/dialect/classpath", Layer.LIBRARY)
module("gherkin/dialect/es", Layer.LIBRARY)
module("gherkin/dialect/pt", Layer.LIBRARY)

// Reporting: every report written from a run's interchange events
module("reporting/api", Layer.CONTRACT)
module("reporting/core", Layer.LIBRARY)
module("reporting/wasm", Layer.LIBRARY)

// Conformance: cases every host must run alike, and their checker
module("conformance", Layer.TEST_KIT)

// Tools
module("tools/cli", Layer.TOOL)
module("tools/intellij-gherkin", Layer.TOOL, published = false)

// ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
// JVM host: reads and runs glue written for the JVM (Java, Kotlin, Groovy, Scala)
// ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

// Composed annotations: @AliasFor, shared by the glue and the tag types
module("jvm/annotation-api", Layer.CONTRACT)

// Gherkin on the JVM: the tag types JVM code declares with @Meta, and how they are read
module("jvm/gherkin/annotation-api", Layer.CONTRACT)
module("jvm/gherkin/tags", Layer.LIBRARY)

// Glue
module("jvm/glue/annotation-api", Layer.CONTRACT)
module("jvm/glue/model-api", Layer.CONTRACT)
module("jvm/glue/rules", Layer.LIBRARY)
module("jvm/glue/tck", Layer.TEST_KIT)

// Platform: the execution tree, how it is built, the runtime running it, and its events as interchange events
module("jvm/platform/api", Layer.CONTRACT)
module("jvm/platform/tree", Layer.LIBRARY)
module("jvm/platform/runtime", Layer.LIBRARY)
module("jvm/platform/interchange", Layer.LIBRARY)
module("jvm/platform/tck", Layer.TEST_KIT)

// Indexer
module("jvm/indexer/api", Layer.CONTRACT)
module("jvm/indexer/core", Layer.LIBRARY)

// Config
module("jvm/config/api", Layer.CONTRACT)
module("jvm/config/smallrye", Layer.ADAPTER)
module("jvm/config/spring", Layer.ADAPTER)
module("jvm/config/micronaut", Layer.ADAPTER)
module("jvm/config/tck", Layer.TEST_KIT)

// Injection
module("jvm/injection/api", Layer.CONTRACT)
module("jvm/injection/guice", Layer.ADAPTER)
module("jvm/injection/spring", Layer.ADAPTER)
module("jvm/injection/micronaut", Layer.ADAPTER)
module("jvm/injection/cdi", Layer.ADAPTER)
module("jvm/injection/tck", Layer.TEST_KIT)

// Runners
module("jvm/runner/core", Layer.RUNNER)
module("jvm/runner/junit5", Layer.RUNNER)
module("jvm/runner/testng", Layer.RUNNER)

// Starters: <stack>/core wires the stack, <stack>/<runner> adds the runner
module("jvm/starter/standalone/core", Layer.STARTER)
module("jvm/starter/standalone/junit5", Layer.STARTER)
module("jvm/starter/standalone/testng", Layer.STARTER)
module("jvm/starter/spring-boot/core", Layer.STARTER)
module("jvm/starter/spring-boot/junit5", Layer.STARTER)
module("jvm/starter/spring-boot/testng", Layer.STARTER)
module("jvm/starter/spring-boot/test", Layer.STARTER)
module("jvm/starter/micronaut/core", Layer.STARTER)
module("jvm/starter/micronaut/junit5", Layer.STARTER)
module("jvm/starter/micronaut/test", Layer.STARTER)
module("jvm/starter/cdi/core", Layer.STARTER)
module("jvm/starter/cdi/junit5", Layer.STARTER)

// Compatibility with other BDD frameworks
module("jvm/compat/cucumber/glue", Layer.LIBRARY)
module("jvm/compat/cucumber/runtime", Layer.LIBRARY)
module("jvm/compat/cucumber/guice", Layer.STARTER)

// Tools
module("jvm/tools/gradle-plugin", Layer.TOOL)
module("jvm/tools/maven-plugin", Layer.TOOL)
module("jvm/tools/intellij-java", Layer.TOOL, published = false)

// Integration tests
module("jvm/integration-tests/fixtures", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/bookstore-testkit", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/execution", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/conformance", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/standalone", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/spring-boot", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/micronaut", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/cucumber-spring", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/cucumber-guice", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/cucumber-cdi", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/cucumber-parity", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/consumer", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/polyglot-java", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/polyglot-kotlin", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/polyglot-groovy", Layer.INTEGRATION_TEST)
module("jvm/integration-tests/polyglot-mixed", Layer.INTEGRATION_TEST)

// ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

// Website and documentation generator
module("website", Layer.SITE)
