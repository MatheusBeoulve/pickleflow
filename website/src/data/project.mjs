export function createProjectData({ version = "0.1.0-SNAPSHOT", group = "io.github.matheusbeoulve.pickleflow", javaVersion = "21" } = {}) {
  const repoUrl = "https://github.com/MatheusBeoulve/pickleflow";
  const ciWorkflowUrl = `${repoUrl}/actions/workflows/ci.yml`;

  return {
    name: "PickleFlow",
    tagline: "Typed Extended Gherkin, compile-time glue indexing, and modular BDD execution for Java.",
    description:
      "PickleFlow is a modular BDD specification and execution platform for Java 21+. It reads standard Gherkin unchanged while adding typed @Meta tag schemas, placeholders, runtime expressions, compile-time annotation processing, JUnit Platform execution, IntelliJ IDEA plugins, and a portable WebAssembly GC parser.",
    version,
    group,
    javaVersion,
    license: "Apache-2.0",
    licenseName: "Apache License, Version 2.0",
    repoUrl,
    ciWorkflowUrl,
    palette: {
      name: "Frosted Aura",
      source: "https://www.figma.com/resource-library/website-color-schemes/",
      frostIce: "#D4DDE2",
      auraSlate: "#5C7E8F",
      auraSlateDeep: "#3D5E6E",
      auraGlow: "#9AB7C7",
      bgCanvas: "#F6F9FB",
      inkPrimary: "#1B2B34",
      inkMuted: "#4A6270"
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
        imageUrl: "https://img.shields.io/badge/Java-21-5C7E8F?style=flat-square",
        linkUrl: "#requirements",
        siteUrl: "#quickstart"
      },
      {
        label: "License: Apache-2.0",
        alt: "Apache-2.0 License",
        imageUrl: "https://img.shields.io/badge/License-Apache%202.0-5C7E8F?style=flat-square",
        linkUrl: "LICENSE",
        siteUrl: `${repoUrl}/blob/main/LICENSE`
      },
      {
        label: "JUnit Platform",
        alt: "JUnit Platform",
        imageUrl: "https://img.shields.io/badge/Runner-JUnit%20Platform-5C7E8F?style=flat-square",
        linkUrl: "#architecture--modules",
        siteUrl: "#modules"
      },
      {
        label: "WasmGC",
        alt: "WebAssembly GC",
        imageUrl: "https://img.shields.io/badge/Gherkin-WebAssembly%20GC-5C7E8F?style=flat-square",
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
        badge: "Compile-Time",
        title: "Annotation Processor Glue Indexing",
        summary:
          "Compile-time glue discovery indexes @Given, @When, @Then step definitions, hooks, converters, parameter types, and @Meta tag schemas—with a Cucumber compatibility processor for existing Cucumber-Java suites."
      },
      {
        id: "expressions",
        badge: "Dynamic",
        title: "Placeholders & Runtime Expressions",
        summary:
          "Resolve Scenario Outline <columns>, configuration placeholders (${key:default}), and runtime expressions (#{#scenario.name}) in a deterministic order across names, steps, DataTables, DocStrings, and tags via SpEL or CEL."
      },
      {
        id: "ide",
        badge: "Tooling",
        title: "IntelliJ IDEA Gherkin & Java Plugins",
        summary:
          "Dedicated IntelliJ plugins provide syntax highlighting, completions, inspections, quick fixes, DocString language injection, and Java glue navigation—verified against IntelliJ 2024.3 and 2025.2."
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
          { artifact: "pickleflow-starter-standalone", path: "starters/standalone", role: "All-in-one starter with JUnit Platform, Guice DI, SpEL, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-spring-boot", path: "starters/spring-boot", role: "Spring Boot starter wiring Spring ApplicationContext, Environment, SpEL, and JUnit Platform" }
        ]
      },
      {
        name: "Core & Annotation Processing",
        description: "Public glue APIs, runtime engine, and compile-time processors.",
        modules: [
          { artifact: "pickleflow-annotation-api", path: "core/annotation-api", role: "Core shared annotations" },
          { artifact: "pickleflow-platform-api", path: "core/platform-api", role: "SPI contracts for runners, containers, descriptors, and execution" },
          { artifact: "pickleflow-glue-annotation-api", path: "core/glue-annotation-api", role: "User-facing @Given, @When, @Then, hook, and parameter annotations" },
          { artifact: "pickleflow-runtime", path: "core/runtime", role: "Core execution engine, lifecycle hooks, policies, and scenario scopes" },
          { artifact: "pickleflow-processor-api", path: "processor/api", role: "Processor SPI, policies (@PolicyBy), and metadata model" },
          { artifact: "pickleflow-processor", path: "processor/core", role: "javac annotation processor indexing PickleFlow glue at compile time" },
          { artifact: "pickleflow-processor-cucumber", path: "processor/cucumber", role: "Compatibility processor for io.cucumber.java glue annotations" }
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
        name: "Config, Expressions, Injection, Reporting & Runners",
        description: "Pluggable SPI adapters for enterprise Java stacks.",
        modules: [
          { artifact: "pickleflow-config-api", path: "config/api", role: "Configuration SPI" },
          { artifact: "pickleflow-config-smallrye", path: "config/smallrye", role: "SmallRye Config adapter" },
          { artifact: "pickleflow-config-spring", path: "config/spring", role: "Spring Environment adapter" },
          { artifact: "pickleflow-expression-api", path: "expression/api", role: "Expression evaluation SPI" },
          { artifact: "pickleflow-expression-spel", path: "expression/spel", role: "Spring Expression Language (SpEL) evaluator" },
          { artifact: "pickleflow-expression-cel", path: "expression/cel", role: "Common Expression Language (CEL) evaluator" },
          { artifact: "pickleflow-injection-api", path: "injection/api", role: "Dependency injection & scenario scope SPI" },
          { artifact: "pickleflow-injection-guice", path: "injection/guice", role: "Google Guice DI adapter" },
          { artifact: "pickleflow-injection-spring", path: "injection/spring", role: "Spring ApplicationContext DI adapter" },
          { artifact: "pickleflow-reporting-api", path: "reporting/api", role: "Reporting SPI" },
          { artifact: "pickleflow-reporting-console", path: "reporting/console", role: "Structured console reporter" },
          { artifact: "pickleflow-reporting-junit-xml", path: "reporting/junit-xml", role: "JUnit XML report writer" },
          { artifact: "pickleflow-runner-core", path: "runners/core", role: "PickleFlowRuntime builder, discovery, and execution coordinator" },
          { artifact: "pickleflow-runner-junit5", path: "runners/junit5", role: "JUnit 5 (JUnit Platform) TestEngine integration" }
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
          { artifact: "pickleflow-website", path: "website", role: "Zero-dependency Frosted Aura static website bundle & README generator" }
        ]
      }
    ],
    quickStart: {
      gradleStandalone: `dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-standalone")
    testAnnotationProcessor("${group}:pickleflow-processor")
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
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <version>3.13.0</version>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>${group}</groupId>
                        <artifactId>pickleflow-processor</artifactId>
                        <version>${version}</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
        </plugin>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-surefire-plugin</artifactId>
            <version>3.5.2</version>
        </plugin>
    </plugins>
</build>`,
      gradleSpringBoot: `dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-spring-boot")
    testAnnotationProcessor("${group}:pickleflow-processor")
}`,
      featureExample: `# extended: true
# language: en
Feature: Standalone Checkout

  @Retry(max = 2)
  Scenario: Apply configured discount and recover on retry
    Given the environment is "\${shop.env:standalone}"
    And the scenario name is "#{#scenario.name}"
    When a flaky gateway succeeds on attempt 2
    Then the configured discount is \${shop.discount:15} percent`,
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
        "JaCoCo 0.8.14 aggregated coverage across core, processor, Gherkin, config, expression, injection, reporting, runners, and starters"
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
    docs: [
      {
        title: "Extended Gherkin Specification",
        repoPath: "docs/extended-gherkin.md",
        siteHref: "extended-gherkin.html",
        description: "Complete syntax, @Meta tag schemas, strict/required tags, DocStrings, placeholders, expressions, dialects, parameter types, and queries."
      },
      {
        title: "Migrating from Cucumber-JVM",
        repoPath: "docs/cucumber-migration.md",
        siteHref: "cucumber-migration.html",
        description: "5-minute Gradle and Maven guide to running existing Cucumber-Java suites on PickleFlow with pickleflow-processor-cucumber."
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
