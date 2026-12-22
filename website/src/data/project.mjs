export function createProjectData({ version = "0.1.0-SNAPSHOT", group = "io.github.matheusbeoulve.pickleflow", javaVersion = "21" } = {}) {
  const repoUrl = "https://github.com/MatheusBeoulve/pickleflow";
  const ciWorkflowUrl = `${repoUrl}/actions/workflows/ci.yml`;

  return {
    name: "PickleFlow",
    tagline: "Typed Extended Gherkin, polyglot Jandex+ASM bytecode indexing, and modular BDD execution for the JVM.",
    description:
      "PickleFlow is a modular BDD specification and execution platform for Java 21+, Kotlin, and Groovy. It reads standard Gherkin unchanged while adding typed @Meta tag schemas, polyglot Jandex+ASM bytecode indexing (no annotation processing or kapt), scoped DI & framework integrations (Guice, Spring Boot, Spring Boot Test, Micronaut), JUnit Platform and TestNG execution, IntelliJ IDEA plugins, and a portable WebAssembly GC parser.",
    version,
    group,
    javaVersion,
    license: "Apache-2.0",
    licenseName: "Apache License, Version 2.0",
    repoUrl,
    ciWorkflowUrl,
    palette: {
      name: "Violet Cloud",
      violet: "#6600CC",
      violetDeep: "#4B0096",
      violetGlow: "#A57BFF",
      violetMist: "#E4DAF5",
      bgCanvas: "#FAF8FF",
      inkPrimary: "#1E1033",
      inkMuted: "#5B4B73"
    },
    badges: [
      {
        label: "CI",
        alt: "CI",
        imageUrl: `${repoUrl}/actions/workflows/ci.yml/badge.svg?branch=main`,
        linkUrl: ciWorkflowUrl
      },
      {
        label: "Java 21",
        alt: "Java 21",
        imageUrl: "https://img.shields.io/badge/Java-21-6600CC?style=flat-square",
        linkUrl: "#requirements",
        siteUrl: "#quickstart"
      },
      {
        label: "License: Apache-2.0",
        alt: "Apache-2.0 License",
        imageUrl: "https://img.shields.io/badge/License-Apache%202.0-6600CC?style=flat-square",
        linkUrl: "LICENSE",
        siteUrl: `${repoUrl}/blob/main/LICENSE`
      },
      {
        label: "JUnit Platform",
        alt: "JUnit Platform",
        imageUrl: "https://img.shields.io/badge/Runner-JUnit%20Platform-6600CC?style=flat-square",
        linkUrl: "#architecture--modules",
        siteUrl: "#modules"
      },
      {
        label: "WasmGC",
        alt: "WebAssembly GC",
        imageUrl: "https://img.shields.io/badge/Gherkin-WebAssembly%20GC-6600CC?style=flat-square",
        linkUrl: "#editor--wasm-tooling",
        siteUrl: "#playground"
      }
    ],
    features: [
      {
        id: "extended-gherkin",
        badge: "Syntax",
        title: "Extended Gherkin & Standard Compatibility",
        summary:
          "Opt into # extended: true per feature or keep plain standard Gherkin (# extended: false). Supports multi-feature files, DocString language injections (json, xml, sql), and pluggable localized dialects (en, es, pt)."
      },
      {
        id: "typed-tags",
        badge: "Schemas",
        title: "Typed @Meta Tag Schemas & Queries",
        summary:
          "Model tags as Java @Meta annotations with typed attributes, defaults, @AliasFor aliases, nested { ... } objects, repeatable/required constraints, strict-tag validation, and boolean tag queries (@Smoke AND @Retry(maxAttempts >= 2))."
      },
      {
        id: "processor",
        badge: "Polyglot",
        title: "Jandex + ASM Bytecode Indexing",
        summary:
          "Indexes compiled .class files from Java, Kotlin, Groovy, and Scala directly with Jandex and ASM—no javac annotation processing, no kapt, and no second compile pass. Includes a Cucumber compatibility BytecodeGlueSource SPI."
      },
      {
        id: "scoped-frameworks",
        badge: "DI & Scopes",
        title: "Scoped Framework & DI Integrations",
        summary:
          "Use @ConfiguredBy tags to replace the active execution Lifetime (ConfigurationScope.replaceLifetime / Execution.proceed(Lifetime)) and delegate directly to Spring Boot Test (@SpringBootTest, @WebMvcTest, @DataJpaTest, @DirtiesContext) via SpringTestConfigurer or Micronaut via MicronautContextConfigurer—backed by reference-counted leases safe for parallel scenarios. Includes Guice standalone, programmatic Spring Boot bootstrapping (SpringApplicationCustomizer), and TestNG starters."
      },
      {
        id: "ide",
        badge: "Tooling",
        title: "IntelliJ IDEA Gherkin & Java Plugins",
        summary:
          "Dedicated IntelliJ plugins provide syntax highlighting, completions, inspections, quick fixes, DocString language injection, Java glue navigation, and gutter runs showing passing and skipped scenarios in the test tree—verified against IntelliJ 2024.3 and 2025.2."
      },
      {
        id: "wasm",
        badge: "Portable",
        title: "TeaVM WebAssembly GC Gherkin Engine",
        summary:
          "The portable Gherkin core compiles to a compact WebAssembly GC ES module with TypeScript definitions for browser editors, Node.js tooling, live diagnostics, formatting, and AST querying."
      }
    ],
    moduleGroups: [
      {
        name: "BOM & Starters",
        description: "Drop-in dependencies and bill of materials for quick adoption.",
        modules: [
          { artifact: "pickleflow-bom", path: "bom", role: "Bill of Materials aligning versions across all PickleFlow artifacts" },
          { artifact: "pickleflow-starter-standalone-core", path: "starters/standalone-core", role: "Shared standalone starter wiring Guice DI, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-standalone", path: "starters/standalone", role: "All-in-one starter with JUnit Platform, Guice DI, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-standalone-testng", path: "starters/standalone-testng", role: "Standalone TestNG starter with Guice DI, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-spring-boot-core", path: "starters/spring-boot-core", role: "Shared Spring Boot starter wiring Spring ApplicationContext and Environment" },
          { artifact: "pickleflow-starter-spring-boot", path: "starters/spring-boot", role: "Spring Boot starter wiring Spring ApplicationContext, Environment, and JUnit Platform" },
          { artifact: "pickleflow-starter-spring-boot-testng", path: "starters/spring-boot-testng", role: "Spring Boot TestNG starter wiring Spring ApplicationContext and Environment" },
          { artifact: "pickleflow-starter-spring-boot-test", path: "starters/spring-boot-test", role: "Spring Boot Test starter delegating scoped lifetimes to TestContextManager (@SpringBootTest, @WebMvcTest, @DirtiesContext)" },
          { artifact: "pickleflow-starter-micronaut-core", path: "starters/micronaut-core", role: "Shared Micronaut starter wiring ApplicationContext and PropertyResolver" },
          { artifact: "pickleflow-starter-micronaut", path: "starters/micronaut", role: "Micronaut starter wiring ApplicationContext, PropertyResolver, and JUnit Platform" }
        ]
      },
      {
        name: "Core, Indexer & Build Plugins",
        description: "Public glue APIs, runtime engine, polyglot Jandex+ASM indexer, build plugins, and Cucumber SPI.",
        modules: [
          { artifact: "pickleflow-annotation-api", path: "core/annotation-api", role: "Core shared annotations" },
          { artifact: "pickleflow-platform-api", path: "core/platform-api", role: "SPI contracts for runners, containers, descriptors, and execution" },
          { artifact: "pickleflow-glue-annotation-api", path: "core/glue-annotation-api", role: "User-facing @Given, @When, @Then, hook, and parameter annotations" },
          { artifact: "pickleflow-runtime", path: "core/runtime", role: "Core execution engine, lifecycle hooks, policies, and scenario scopes" },
          { artifact: "pickleflow-indexer-api", path: "core/indexer-api", role: "Tag behavior annotations (@PolicyBy, @ConfiguredBy, @Group, @SharedResource) and FeatureSource SPI" },
          { artifact: "pickleflow-indexer", path: "indexer", role: "Polyglot Jandex+ASM bytecode indexer for Java, Kotlin, Groovy, and Scala (no APT/kapt)" },
          { artifact: "pickleflow-gradle-plugin", path: "plugins/gradle", role: "Gradle plugin running PickleFlow's polyglot Jandex+ASM indexer with WorkerExecutor isolation" },
          { artifact: "pickleflow-maven-plugin", path: "plugins/maven", role: "Maven plugin running PickleFlow's polyglot Jandex+ASM indexer (index & index-main goals)" },
          { artifact: "pickleflow-cucumber", path: "cucumber", role: "Cucumber compatibility BytecodeGlueSource SPI and runtime adapters for io.cucumber.java" }
        ]
      },
      {
        name: "Gherkin Toolkit, Dialects & WebAssembly",
        description: "Zero-reflection portable parser, AST, formatter, query engine, and WasmGC distribution.",
        modules: [
          { artifact: "pickleflow-gherkin-model", path: "gherkin/model", role: "Immutable Gherkin AST, @Meta, and @MetaTarget model" },
          { artifact: "pickleflow-gherkin-api", path: "gherkin/api", role: "Parser, analyzer, formatter, and query public interfaces" },
          { artifact: "pickleflow-gherkin-syntax", path: "gherkin/syntax", role: "Lexer, token highlighting, and Extended Gherkin syntax parser" },
          { artifact: "pickleflow-gherkin", path: "gherkin/core", role: "Portable Gherkin analysis, validation, editing, and query engine" },
          { artifact: "pickleflow-gherkin-jvm", path: "gherkin/jvm", role: "JVM classpath vocabulary and dialect discovery" },
          { artifact: "pickleflow-gherkin-wasm", path: "gherkin/wasm", role: "TeaVM WebAssembly GC module, ES facade, and TypeScript types (the distribution is the `wasm` classifier ZIP)" },
          { artifact: "pickleflow-gherkin-dialect-es", path: "gherkin/dialects/es", role: "Spanish localized Gherkin dialect pack" },
          { artifact: "pickleflow-gherkin-dialect-pt", path: "gherkin/dialects/pt", role: "Portuguese localized Gherkin dialect pack" }
        ]
      },
      {
        name: "Config, Injection, Reporting & Runners",
        description: "Pluggable SPI adapters for enterprise Java stacks.",
        modules: [
          { artifact: "pickleflow-config-api", path: "config/api", role: "Configuration SPI" },
          { artifact: "pickleflow-config-smallrye", path: "config/smallrye", role: "SmallRye Config adapter" },
          { artifact: "pickleflow-config-spring", path: "config/spring", role: "Spring Environment adapter" },
          { artifact: "pickleflow-config-micronaut", path: "config/micronaut", role: "Micronaut PropertyResolver adapter" },
          { artifact: "pickleflow-injection-api", path: "injection/api", role: "Dependency injection & scenario scope SPI" },
          { artifact: "pickleflow-injection-guice", path: "injection/guice", role: "Google Guice DI adapter" },
          { artifact: "pickleflow-injection-spring", path: "injection/spring", role: "Spring ApplicationContext DI adapter" },
          { artifact: "pickleflow-injection-micronaut", path: "injection/micronaut", role: "Micronaut ApplicationContext DI adapter" },
          { artifact: "pickleflow-reporting-api", path: "reporting/api", role: "Reporting SPI" },
          { artifact: "pickleflow-reporting-console", path: "reporting/console", role: "Structured console reporter" },
          { artifact: "pickleflow-reporting-junit-xml", path: "reporting/junit-xml", role: "JUnit XML report writer" },
          { artifact: "pickleflow-reporting-results", path: "reporting/results", role: "Run results as newline-delimited JSON in the interchange format" },
          { artifact: "pickleflow-reporting-teamcity", path: "reporting/teamcity", role: "TeamCity service-message reporter" },
          { artifact: "pickleflow-reporting-events", path: "reporting/events", role: "Structured JSON-line event reporter" },
          { artifact: "pickleflow-runner-core", path: "runners/core", role: "PickleFlowRuntime builder, discovery, and execution coordinator" },
          { artifact: "pickleflow-runner-junit5", path: "runners/junit5", role: "JUnit 5 (JUnit Platform) TestEngine integration" },
          { artifact: "pickleflow-runner-testng", path: "runners/testng", role: "TestNG runner integration" }
        ]
      },
      {
        name: "IDE Plugins & Project Website",
        description: "Developer experience and static documentation generator.",
        modules: [
          { artifact: "pickleflow-intellij-gherkin", path: "editors/intellij/gherkin", role: "IntelliJ plugin for Extended Gherkin editing, inspections, and tag queries" },
          { artifact: "pickleflow-intellij-java", path: "editors/intellij/java", role: "IntelliJ plugin linking Java glue, step usages, and unused-glue inspections" },
          { artifact: "pickleflow-cli", path: "cli", role: "Language-neutral host CLI and MCP server for live vocabulary indexing, validation, querying, and formatting" },
          { artifact: "pickleflow-interchange", path: "interchange", role: "Language-neutral interchange formats (JSON schemas and codecs) between producers, runners, and tools" },
          { artifact: "pickleflow-website", path: "website", role: "Violet Cloud static website bundle, CodeMirror playground & README generator" }
        ]
      }
    ],
    quickStart: {
      gradleStandalone: `plugins {
    java
    id("io.github.matheusbeoulve.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-standalone")
}`,
      mavenStandalone: `<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>${group}</groupId>
            <artifactId>pickleflow-bom</artifactId>
            <version>${version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>${group}</groupId>
        <artifactId>pickleflow-starter-standalone</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>${group}</groupId>
            <artifactId>pickleflow-maven-plugin</artifactId>
            <version>${version}</version>
            <executions>
                <execution>
                    <goals>
                        <goal>index</goal>
                    </goals>
                </execution>
            </executions>
        </plugin>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-surefire-plugin</artifactId>
            <version>3.5.2</version>
        </plugin>
    </plugins>
</build>`,
      gradleSpringBoot: `plugins {
    java
    id("io.github.matheusbeoulve.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-spring-boot")
}`,
      gradleSpringBootTest: `plugins {
    java
    id("io.github.matheusbeoulve.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-spring-boot")
    testImplementation("${group}:pickleflow-starter-spring-boot-test")
}`,
      gradleMicronaut: `plugins {
    java
    id("io.github.matheusbeoulve.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-micronaut")
    testAnnotationProcessor("io.micronaut:micronaut-inject-java")
}`,
      springTestConfiguredByExample: `@SpringBootTest(classes = ShopConfig.class, properties = "shop.greeting=hello")
public static class ShopSpringSpec {}

public static final class ShopSpringConfigurer implements Configurer {
    @Override
    public void configure(ConfigurationScope scope) {
        SpringTestConfigurer.of(ShopSpringSpec.class).configure(scope);
    }
}

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@ConfiguredBy(ShopSpringConfigurer.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface WithShopSpring {}`,
      micronautConfiguredByExample: `public static final class ShopMicronautConfigurer implements Configurer {
    @Override
    public void configure(ConfigurationScope scope) {
        MicronautContextConfigurer.builder()
                .environments("shop")
                .property("shop.greeting", "hello")
                .build()
                .configure(scope);
    }
}

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@ConfiguredBy(ShopMicronautConfigurer.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface WithShopMicronaut {}`,
      featureExample: `# extended: true
# language: en
Feature: Standalone Checkout

  @Retry(max = 2)
  Scenario: Apply configured discount and recover on retry
    Given the environment is "standalone"
    And the scenario name is "Apply configured discount and recover on retry"
    When a flaky gateway succeeds on attempt 2
    Then the configured discount is 15 percent`,
      javaExample: `package io.example.checkout;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int max() default 2;
}

public class CheckoutSteps {
    @Given("the environment is {string}")
    public void environmentIs(String env) { /* ... */ }

    @When("a flaky gateway succeeds on attempt {int}")
    public void flakyGateway(int attempt) { /* ... */ }

    @Then("the configured discount is {int} percent")
    public void discountIs(int percent) { /* ... */ }
}`
    },
    ci: {
      workflowFile: ".github/workflows/ci.yml",
      triggers: ["push (main)", "pull_request (main)", "workflow_dispatch"],
      jobs: [
        {
          id: "build-and-check",
          name: "Build & Check",
          environment: "Ubuntu · Java 21 (Temurin) · Node.js 24 · Google Chrome",
          summary:
            "Runs ./gradlew check (excluding IntelliJ checks) across all library, processor, Gherkin, WasmGC browser/Node IT, starter, integration-test, and website modules; uploads JaCoCo aggregated coverage, test reports on failure, and the static website bundle artifact."
        },
        {
          id: "intellij-plugins",
          name: "IntelliJ Plugins (Check, IT & Verifier)",
          environment: "Ubuntu · Java 21 (Temurin)",
          summary:
            "Runs check, integrationTest, and verifyPlugin for both :pickleflow-intellij-gherkin and :pickleflow-intellij-java against IntelliJ Platform 2024.3 and 2025.2, uploading verifier reports."
        },
        {
          id: "qodana",
          name: "Qodana",
          environment: "Ubuntu · Java 21 · jetbrains/qodana-jvm-community:2025.2",
          summary:
            "Runs JetBrains Qodana static analysis with the qodana.recommended profile (qodana.yaml)."
        },
        {
          id: "cucumber-compatibility",
          name: "Cucumber Compat Matrix",
          environment: "Ubuntu · Java 21 (Temurin) · Maven Local",
          summary:
            "Publishes PickleFlow artifacts to Maven Local and executes upstream cucumber/cucumber-jvm v7.20.1 calculator examples (JUnit 5, JUnit 4, CLI) via .github/compat/run-compat.sh."
        }
      ],
      compatMatrix: [
        "cucumber-jvm-calculator-junit5 (cucumber-jvm v7.20.1)",
        "cucumber-jvm-calculator-junit4 (cucumber-jvm v7.20.1)",
        "cucumber-jvm-calculator-cli (cucumber-jvm v7.20.1)"
      ],
      qualityStandards: [
        "Java 21 target with JPMS (module-info.java) and strict module boundary checks (verifyModuleBoundaries)",
        "JSpecify @NullMarked enforced at compile time by NullAway + ErrorProne (-Werror)",
        "Checkstyle 10.26.1 with zero warnings/errors and Javadoc -Xwerror",
        "No internal third-party implementation APIs (verifyNoInternalThirdPartyApis)",
        "JaCoCo 0.8.14 aggregated coverage across core, processor, Gherkin, config, injection, reporting, runners, and starters"
      ]
    },
    commands: [
      {
        title: "Full library, Wasm & website verification",
        command: "./gradlew check -x :pickleflow-intellij-gherkin:check -x :pickleflow-intellij-java:check"
      },
      {
        title: "Build static website bundle & ZIP archive",
        command: "./gradlew :pickleflow-website:build"
      },
      {
        title: "Regenerate root README.md and docs logos",
        command: "./gradlew :pickleflow-website:syncReadme"
      },
      {
        title: "Build & install local IntelliJ plugins",
        command: "./gradlew installLocalPlugins"
      }
    ],
    // What the website shows; the README keeps the fuller reference above.
    site: {
      headline: "Gherkin for the JVM, indexed straight from bytecode.",
      lead:
        "PickleFlow runs your .feature files on the JUnit Platform across Java, Kotlin, Groovy, and Scala. A Jandex + ASM indexer checks them against compiled bytecode with no annotation processing or kapt, so mistyped tags and ambiguous steps fail the build instead of the test run.",
      facts: ["Java 21+ · Kotlin · Groovy", "JUnit Platform", "Apache-2.0"],
      highlights: [
        {
          title: "Your features, unchanged",
          text: "Standard Gherkin runs as written. Add `# extended: true` to a file when you want typed tags and more."
        },
        {
          title: "Tags with a schema",
          text: "Declare a tag as a Java annotation with `@Meta`. Its attributes are typed, completed in the editor, and validated by the build."
        },
        {
          title: "Polyglot bytecode indexing",
          text: "Jandex + ASM indexes Java, Kotlin, Groovy, and Scala `.class` files directly—4×–7× faster than `javac` APT, with zero `kapt` and direct bytecode bridges."
        },
        {
          title: "Scoped DI & test frameworks",
          text: "Swap the active `Lifetime` from a `@ConfiguredBy` tag to run `@SpringBootTest`, `@WebMvcTest`, `@DirtiesContext`, or Micronaut contexts per scope—safe in parallel."
        },
        {
          title: "Run anywhere",
          text: "Execute on JUnit Platform, TestNG, or the CLI with console, JUnit XML, NDJSON, and TeamCity reporters."
        },
        {
          title: "Made for the IDE",
          text: "IntelliJ IDEA plugins add completion, glue navigation, inspections, quick fixes, and gutter runs showing passing and skipped scenarios."
        }
      ],
      example: [
        {
          id: "feature",
          file: "checkout.feature",
          language: "gherkin",
          code: `# extended: true
Feature: Checkout

  @Retry(maxAttempts = 3)
  Scenario: Pay by card
    Given a cart with 2 books
    When the customer pays by card
    Then the order is confirmed`
        },
        {
          id: "steps",
          file: "CheckoutSteps.java",
          language: "java",
          code: `public class CheckoutSteps {

    @Given("a cart with {int} books")
    public void cartWithBooks(int books) { /* ... */ }

    @When("the customer pays by card")
    public void payByCard() { /* ... */ }

    @Then("the order is confirmed")
    public void orderConfirmed() { /* ... */ }
}`
        },
        {
          id: "tag",
          file: "Retry.java",
          language: "java",
          code: `@Meta(targets = MetaTarget.SCENARIO)
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int maxAttempts() default 3;
}`
        }
      ],
      run: "./gradlew test"
    },
    docs: [
      {
        title: "Extended Gherkin Specification",
        repoPath: "docs/extended-gherkin.md",
        siteHref: "extended-gherkin.html",
        description: "Complete syntax, @Meta tag schemas, strict/required tags, DocStrings, dialects, parameter types, and queries."
      },
      {
        title: "Migrating from Cucumber-JVM",
        repoPath: "docs/cucumber-migration.md",
        siteHref: "cucumber-migration.html",
        description: "5-minute Gradle and Maven guide to running existing Cucumber-Java suites on PickleFlow with pickleflow-cucumber."
      },
      {
        title: "Interchange Formats",
        repoPath: "docs/interchange-formats.md",
        siteHref: `${repoUrl}/blob/main/docs/interchange-formats.md`,
        description: "The language-neutral vocabulary and diagnostics formats producers write and the CLI and MCP server read: schemas, locations, codes, and versioning."
      },
      {
        title: "Agent & Contributor Engineering Rules",
        repoPath: "docs/agent-instructions.md",
        siteHref: `${repoUrl}/blob/main/docs/agent-instructions.md`,
        description: "Module boundary rules, centralized version catalog, JPMS, NullAway, ErrorProne, Checkstyle, and Javadoc conventions."
      }
    ]
  };
}
