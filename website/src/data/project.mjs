export function createProjectData({ version = "0.1.0-SNAPSHOT", group = "io.github.pickleflow", javaVersion = "21" } = {}) {
  const repoUrl = "https://github.com/MatheusBeoulve/pickleflow";
  const ciWorkflowUrl = `${repoUrl}/actions/workflows/ci.yml`;

  // The one example the README, the website's hero and its playground all show: a bookstore's checkout
  const example = {
    feature: `# extended: true
@Owner(team = "payments")
Feature: Checking out

  Background:
    Given the catalog has these books:
      | title      | price | stock |
      | Dune       | 12.99 | 5     |
      | The Hobbit | 10.50 | 3     |

  @smoke
  Scenario Outline: The cart adds up the copies
    When I add <copies> copies of "Dune" to my cart
    Then my cart total is <total>

    Examples:
      | copies | total |
      | 1      | 12.99 |
      | 3      | 38.97 |

  @Retry(maxAttempts = 3)
  Scenario: Paying while the payment provider wakes up
    When I add 2 copies of "The Hobbit" to my cart
    And I check out
    Then my order of 21.00 is confirmed`,
    query: "@smoke or @Retry(maxAttempts >= 2)",
    steps: {
      java: `package com.example.bookstore;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CheckoutSteps {

    private final Bookstore store = new Bookstore();

    @Given("the catalog has these books:")
    public void catalogHas(DataTable books) {
        for (var row : books.asMaps()) {
            store.stock(row.get("title"), new BigDecimal(row.get("price")),
                    Integer.parseInt(row.get("stock")));
        }
    }

    @When("I add {int} copies of {string} to my cart")
    public void addCopies(int copies, String title) {
        store.addToCart(title, copies);
    }

    @When("I check out")
    public void checkOut() {
        store.checkOut();
    }

    @Then("my cart total is {bigdecimal}")
    public void cartTotalIs(BigDecimal total) {
        assertEquals(total, store.cartTotal());
    }

    @Then("my order of {bigdecimal} is confirmed")
    public void orderIsConfirmed(BigDecimal total) {
        assertEquals(total, store.lastOrder().total());
    }
}`,
      kotlin: `package com.example.bookstore

import io.github.pickleflow.gherkin.model.DataTable
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals

class CheckoutSteps {

    private val store = Bookstore()

    @Given("the catalog has these books:")
    fun catalogHas(books: DataTable) {
        for (row in books.asMaps()) {
            store.stock(row.getValue("title"), BigDecimal(row.getValue("price")),
                row.getValue("stock").toInt())
        }
    }

    @When("I add {int} copies of {string} to my cart")
    fun addCopies(copies: Int, title: String) = store.addToCart(title, copies)

    @When("I check out")
    fun checkOut() = store.checkOut()

    @Then("my cart total is {bigdecimal}")
    fun cartTotalIs(total: BigDecimal) = assertEquals(total, store.cartTotal())

    @Then("my order of {bigdecimal} is confirmed")
    fun orderIsConfirmed(total: BigDecimal) = assertEquals(total, store.lastOrder().total)
}`,
      groovy: `package com.example.bookstore

import io.github.pickleflow.gherkin.model.DataTable
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When

class CheckoutSteps {

    private final Bookstore store = new Bookstore()

    @Given('the catalog has these books:')
    void catalogHas(DataTable books) {
        books.asMaps().each { row ->
            store.stock(row.title, new BigDecimal(row.price), row.stock as int)
        }
    }

    @When('I add {int} copies of {string} to my cart')
    void addCopies(int copies, String title) {
        store.addToCart(title, copies)
    }

    @When('I check out')
    void checkOut() {
        store.checkOut()
    }

    @Then('my cart total is {bigdecimal}')
    void cartTotalIs(BigDecimal total) {
        assert store.cartTotal() == total
    }

    @Then('my order of {bigdecimal} is confirmed')
    void orderIsConfirmed(BigDecimal total) {
        assert store.lastOrder().total == total
    }
}`,
      cucumber: `package com.example.bookstore;

import io.cucumber.datatable.DataTable;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Unchanged Cucumber glue: PickleFlow runs it as it is
public class CheckoutSteps {

    private final Bookstore store = new Bookstore();

    @Given("the catalog has these books:")
    public void catalogHas(DataTable books) {
        for (var row : books.asMaps()) {
            store.stock(row.get("title"), new BigDecimal(row.get("price")),
                    Integer.parseInt(row.get("stock")));
        }
    }

    @When("I add {int} copies of {string} to my cart")
    public void addCopies(int copies, String title) {
        store.addToCart(title, copies);
    }

    @When("I check out")
    public void checkOut() {
        store.checkOut();
    }

    @Then("my cart total is {bigdecimal}")
    public void cartTotalIs(BigDecimal total) {
        assertEquals(total, store.cartTotal());
    }

    @Then("my order of {bigdecimal} is confirmed")
    public void orderIsConfirmed(BigDecimal total) {
        assertEquals(total, store.lastOrder().total());
    }
}`
    },
    owner: `package com.example.bookstore;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

// Defined once by the platform team: every feature must say which team owns it
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO},
        required = MetaTarget.FEATURE,
        description = "The team that owns this specification")
@Retention(RetentionPolicy.RUNTIME)
public @interface Owner {
    String team();
}`,
    retry: `package com.example.bookstore;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.platform.api.PolicyBy;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

// A tag with behavior: RetryPolicy runs a failing scenario again
@Meta(targets = MetaTarget.SCENARIO,
        description = "Runs a failing scenario again, up to maxAttempts times")
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int maxAttempts() default 3;
}`,
    retryPolicy: `package com.example.bookstore;

import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;

public final class RetryPolicy implements Middleware {

    private final int maxAttempts;

    public RetryPolicy(Retry retry) {
        this.maxAttempts = retry.maxAttempts();
    }

    @Override
    public void execute(Execution scenario) throws Throwable {
        for (int attempt = 1; ; attempt++) {
            try {
                scenario.proceed();
                return;
            } catch (AssertionError failure) {
                if (attempt >= maxAttempts) {
                    throw failure;
                }
            }
        }
    }
}`
  };


  return {
    name: "PickleFlow",
    example,
    tagline: "Specs your software has to pass.",
    description:
      "PickleFlow is an open-source platform for spec-driven development where the spec actually runs: behavior written in Gherkin, checked against your code on every run, governed by typed tags, and open to your AI assistant through an MCP server.",
    siteUrl: "https://matheusbeoulve.github.io/pickleflow/",
    status: {
      title: "Still in development",
      text: "PickleFlow isn't released yet. The first alpha is planned for February 2027; until then, APIs, syntax and artifacts may change without notice."
    },
    // The pitch both the README and the website tell: only what PickleFlow does today
    pitch: {
      problem:
        "Most specs go stale the day the code ships. Requirements live in one place, the code in another, and nothing checks whether they still agree. As AI writes more of the code, that gap grows faster than anyone can review it.",
      answer:
        "PickleFlow is an open-source platform for spec-driven development where the spec actually runs. You write behavior in Gherkin: plain sentences that product people, engineers and testers can all read. PickleFlow wires those sentences to your code and runs them on the test platform you already use. When something stops behaving as agreed, a scenario fails and tells you exactly which behavior broke. The spec stops being a document someone has to trust. It becomes something that's always proven.",
      pillars: [
        {
          title: "Governance without gatekeeping",
          text:
            "Extended Gherkin gives tags real meaning. Your platform team defines once what a good scenario has to declare: who owns it, how it may retry, which resources it locks, which tags are required and where. These aren't conventions on a wiki page. The editor flags a missing owner or a wrong value as people type, and the same rules run in your pipeline. Change a rule in one place, and every team works to it from then on."
        },
        {
          title: "Every team keeps its own language",
          text:
            "Because tags are typed, a team can build its own version of the shared ones, with its own names, its own defaults and its own vocabulary for the part of the business it owns. It still answers to the same rules. Platform teams get consistency, and delivery teams keep their pace."
        },
        {
          title: "An assistant that knows your project, not just your prompt",
          text:
            "PickleFlow's MCP server gives AI assistants a direct view of your workspace: the steps already wired to code, the tags and their rules, the scenarios and their results. Your assistant can draft a scenario that reuses real steps and passes your rules, find the scenarios a change affects, spot steps nobody uses, audit the workspace and run the specs to show where things stand. It's held to the same checks as everyone else, and it sees the same picture as your editor, your reports and your command line."
        },
        {
          title: "Coming from Cucumber?",
          text:
            "Most Cucumber-JVM suites run on PickleFlow unchanged, with the same feature files and the same step definitions. The switch takes about five minutes, and you can adopt the rest at your own pace."
        }
      ],
      closing: "Write what it should do. Prove that it does. Keep proving it.",
      worksWith: ["Java, Kotlin and Groovy", "JUnit 5/6 and TestNG", "Spring Boot, Micronaut and Guice", "IntelliJ IDEA"]
    },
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
        linkUrl: "#architecture",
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
        title: "Extended Gherkin, standard underneath",
        summary:
          "Existing feature files run unchanged. Add `# extended: true` to a file for tags with attributes, several features per file and DocStrings that name their content (json, xml, sql). English is built in; Spanish and Portuguese come as dialect jars, and a project can add its own."
      },
      {
        id: "typed-tags",
        badge: "Governance",
        title: "Typed tags your platform team governs",
        summary:
          "A tag is an `@Meta` annotation: typed attributes, defaults, aliases and translations, nested objects, and where it may appear. `required` makes a tag mandatory, like the bookstore's `@Owner(team)` on every feature; strict tags reject the ones nobody declared. A tag can also change how scenarios run: `@Retry` through a policy, a shared resource through a lock."
      },
      {
        id: "queries",
        badge: "Queries",
        title: "Select scenarios by what their tags say",
        summary:
          "Queries compare typed values, names and files: `@smoke or @Retry(maxAttempts >= 2)`, `@Owner(team = \"payments\") and not is:outline`, `file:**/checkout/**`. The same language filters a run, the CLI and the MCP server."
      },
      {
        id: "indexer",
        badge: "Polyglot",
        title: "Glue in any JVM language, read from bytecode",
        summary:
          "Steps in Java, Kotlin, Groovy or Scala are indexed from compiled classes with Jandex and ASM: no annotation processing, no kapt, no second compile. Cucumber glue is read by the same rules, so most Cucumber-JVM suites run as they are."
      },
      {
        id: "runners",
        badge: "Runners",
        title: "Runs where your tests already run",
        summary:
          "Each scenario is a JUnit Platform or TestNG test. Starters wire Guice, Spring Boot, Spring Boot Test, Micronaut or CDI; an `@ConfiguredBy` tag gives a feature, rule or scenario its own framework context, shared safely across parallel scenarios. Reports cover the console, JUnit XML, JSON results and events, and TeamCity."
      },
      {
        id: "tooling",
        badge: "Tooling",
        title: "Editor, command line and AI assistant",
        summary:
          "IntelliJ IDEA plugins highlight, complete, inspect and fix specs, navigate to glue, and run scenarios from the gutter. The `pickleflow` CLI validates, formats and queries a workspace, and `pickleflow mcp` serves it to AI assistants. The parser and the reports also ship as WebAssembly modules for browsers and Node.js."
      }
    ],
    moduleGroups: [
      {
        name: "BOM & Starters",
        description: "Drop-in dependencies and bill of materials for quick adoption: each stack's starter, and the one that adds JUnit 5 or TestNG to it.",
        modules: [
          { artifact: "pickleflow-bom", path: "bom", role: "Bill of Materials aligning versions across all PickleFlow artifacts" },
          { artifact: "pickleflow-starter-standalone", path: "jvm/starter/standalone/core", role: "Shared standalone starter wiring Guice DI, SmallRye Config, and reporters, with @GuiceScenarios for injectors of their own" },
          { artifact: "pickleflow-starter-standalone-junit5", path: "jvm/starter/standalone/junit5", role: "All-in-one starter with JUnit Platform, Guice DI, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-standalone-testng", path: "jvm/starter/standalone/testng", role: "Standalone TestNG starter with Guice DI, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-spring-boot", path: "jvm/starter/spring-boot/core", role: "Shared Spring Boot starter: the run's glue from a plain Spring context" },
          { artifact: "pickleflow-starter-spring-boot-junit5", path: "jvm/starter/spring-boot/junit5", role: "Spring Boot starter with the JUnit Platform runner" },
          { artifact: "pickleflow-starter-spring-boot-testng", path: "jvm/starter/spring-boot/testng", role: "Spring Boot starter with the TestNG runner" },
          { artifact: "pickleflow-starter-spring-boot-test", path: "jvm/starter/spring-boot/test", role: "@SpringScenarios: scenarios run as Spring tests (@SpringBootTest, @WebMvcTest, @MockitoBean, @DirtiesContext) through TestContextManager" },
          { artifact: "pickleflow-starter-cdi", path: "jvm/starter/cdi/core", role: "Shared runner-agnostic CDI starter: a Jakarta CDI SE container for each scenario, which @CdiScenarios can describe, SmallRye Config, and reporters" },
          { artifact: "pickleflow-starter-cdi-junit5", path: "jvm/starter/cdi/junit5", role: "CDI starter bundled with the JUnit 5 runner" },
          { artifact: "pickleflow-starter-micronaut", path: "jvm/starter/micronaut/core", role: "Shared Micronaut starter: the run's glue from a plain Micronaut context, and MicronautContextConfigurer" },
          { artifact: "pickleflow-starter-micronaut-junit5", path: "jvm/starter/micronaut/junit5", role: "Micronaut starter with the JUnit Platform runner" },
          { artifact: "pickleflow-starter-micronaut-test", path: "jvm/starter/micronaut/test", role: "@MicronautScenarios: scenarios run as tests of a @MicronautTest class (@MockBean, @Property, test transactions rolled back)" }
        ]
      },
      {
        name: "Gherkin Toolkit, Interchange, Reporting & WebAssembly",
        description: "Language-neutral: zero-reflection portable parser, AST, formatter, query engine, dialects, the interchange formats every producer and tool shares, the reports, each a listener of a run's interchange events, and the WasmGC distribution.",
        modules: [
          { artifact: "pickleflow-gherkin-model", path: "gherkin/model", role: "Immutable Gherkin AST, tag type, and vocabulary model" },
          { artifact: "pickleflow-gherkin-api", path: "gherkin/api", role: "Parser, analyzer, formatter, and query public interfaces" },
          { artifact: "pickleflow-gherkin-syntax", path: "gherkin/syntax", role: "Lexer, token highlighting, and Extended Gherkin syntax parser" },
          { artifact: "pickleflow-gherkin", path: "gherkin/core", role: "Portable Gherkin analysis, validation, editing, and query engine" },
          { artifact: "pickleflow-gherkin-dialect-classpath", path: "gherkin/dialect/classpath", role: "Dialect packs discovered on the class path" },
          { artifact: "pickleflow-gherkin-interchange", path: "gherkin/interchange", role: "Gherkin diagnostics in the language-neutral interchange format" },
          { artifact: "pickleflow-gherkin-wasm", path: "gherkin/wasm", role: "TeaVM WebAssembly GC module, ES facade, and TypeScript types (the distribution is the `wasm` classifier ZIP)" },
          { artifact: "pickleflow-gherkin-dialect-es", path: "gherkin/dialect/es", role: "Spanish localized Gherkin dialect pack" },
          { artifact: "pickleflow-gherkin-dialect-pt", path: "gherkin/dialect/pt", role: "Portuguese localized Gherkin dialect pack" },
          { artifact: "pickleflow-interchange", path: "interchange", role: "Language-neutral interchange formats (JSON schemas and codecs) between producers, runners, and tools" },
          { artifact: "pickleflow-reporting-api", path: "reporting/api", role: "What a report is: a listener of a run's interchange events" },
          { artifact: "pickleflow-reporting", path: "reporting/core", role: "The reports, each a listener of a run's interchange events writing where its host says: console, JUnit XML, Cucumber JSON, results and events (interchange JSON), TeamCity service messages" },
          { artifact: "pickleflow-reporting-wasm", path: "reporting/wasm", role: "The reports as a TeaVM WebAssembly GC module, ES facade, and TypeScript types, for a host of any language to write them from a run's events (the distribution is the `wasm` classifier ZIP)" }
        ]
      },
      {
        name: "JVM Glue, Platform & Indexer",
        description: "Public glue APIs, the shared glue rules, the execution tree and runtime engine, the polyglot Jandex+ASM indexer, and Cucumber compatibility.",
        modules: [
          { artifact: "pickleflow-annotation-api", path: "jvm/annotation-api", role: "@AliasFor and the composed-annotation model every JVM annotation reader implements" },
          { artifact: "pickleflow-gherkin-annotation-api", path: "jvm/gherkin/annotation-api", role: "@Meta, the annotation JVM code declares Gherkin tag types with" },
          { artifact: "pickleflow-gherkin-tags", path: "jvm/gherkin/tags", role: "Gherkin tag types read from @Meta-annotated JVM classes" },
          { artifact: "pickleflow-glue-annotation-api", path: "jvm/glue/annotation-api", role: "User-facing @Given, @When, @Then, hook, and parameter annotations" },
          { artifact: "pickleflow-glue-model-api", path: "jvm/glue/model-api", role: "The glue model every host reads glue into, the backend contract hosts read code through, and the GlueDialect SPI" },
          { artifact: "pickleflow-glue-rules", path: "jvm/glue/rules", role: "The one implementation of the JVM glue rules, and glue written out in the interchange formats" },
          { artifact: "pickleflow-platform-api", path: "jvm/platform/api", role: "SPI contracts for runners, containers, descriptors, and execution, and tag behaviors (@PolicyBy, @ConfiguredBy, @Group, @SharedResource)" },
          { artifact: "pickleflow-platform-tree", path: "jvm/platform/tree", role: "Builds the execution tree from parsed features and bound glue, for the runtime and the indexer alike" },
          { artifact: "pickleflow-platform-runtime", path: "jvm/platform/runtime", role: "Core execution engine, lifecycle hooks, policies, and scenario scopes" },
          { artifact: "pickleflow-indexer-api", path: "jvm/indexer/api", role: "FeatureSource, the indexer's extension point for features it does not read itself" },
          { artifact: "pickleflow-indexer", path: "jvm/indexer/core", role: "Polyglot Jandex+ASM bytecode indexer for Java, Kotlin, Groovy, and Scala (no APT/kapt)" },
          { artifact: "pickleflow-compat-cucumber-glue", path: "jvm/compat/cucumber/glue", role: "The Cucumber glue dialect: io.cucumber.java glue read as PickleFlow glue over any backend" },
          { artifact: "pickleflow-compat-cucumber-runtime", path: "jvm/compat/cucumber/runtime", role: "Runtime adapters io.cucumber.java glue runs through, with the Cucumber glue dialect" },
          { artifact: "pickleflow-compat-cucumber-guice", path: "jvm/compat/cucumber/guice", role: "cucumber-guice on PickleFlow: every scenario's glue from the InjectorSource's injector, @ScenarioScoped kept to the scenario" }
        ]
      },
      {
        name: "Config, Injection & Runners",
        description: "Pluggable SPI adapters for enterprise Java stacks and test runners.",
        modules: [
          { artifact: "pickleflow-config-api", path: "jvm/config/api", role: "Configuration SPI" },
          { artifact: "pickleflow-config-smallrye", path: "jvm/config/smallrye", role: "SmallRye Config adapter" },
          { artifact: "pickleflow-config-spring", path: "jvm/config/spring", role: "Spring Environment adapter" },
          { artifact: "pickleflow-config-micronaut", path: "jvm/config/micronaut", role: "Micronaut PropertyResolver adapter" },
          { artifact: "pickleflow-injection-api", path: "jvm/injection/api", role: "Dependency injection & scenario scope SPI" },
          { artifact: "pickleflow-injection-guice", path: "jvm/injection/guice", role: "Google Guice DI adapter" },
          { artifact: "pickleflow-injection-spring", path: "jvm/injection/spring", role: "Spring ApplicationContext DI adapter" },
          { artifact: "pickleflow-injection-micronaut", path: "jvm/injection/micronaut", role: "Micronaut ApplicationContext DI adapter" },
          { artifact: "pickleflow-injection-cdi", path: "jvm/injection/cdi", role: "Jakarta CDI SE DI adapter: a CDI container for each lifetime that looks objects up" },
          { artifact: "pickleflow-platform-interchange", path: "jvm/platform/interchange", role: "A JVM run's platform events as interchange run events" },
          { artifact: "pickleflow-runner", path: "jvm/runner/core", role: "PickleFlowRuntime builder, discovery, and execution coordinator" },
          { artifact: "pickleflow-runner-junit5", path: "jvm/runner/junit5", role: "JUnit 5 (JUnit Platform) TestEngine integration" },
          { artifact: "pickleflow-runner-testng", path: "jvm/runner/testng", role: "TestNG runner integration" }
        ]
      },
      {
        name: "Tools & Project Website",
        description: "The CLI, build plugins, IDE plugins, and the static documentation generator.",
        modules: [
          { artifact: "pickleflow-cli", path: "tools/cli", role: "Language-neutral host CLI and MCP server for live vocabulary indexing, validation, querying, and formatting" },
          { artifact: "pickleflow-intellij-gherkin", path: "tools/intellij-gherkin", role: "IntelliJ plugin for Extended Gherkin editing, inspections, and tag queries" },
          { artifact: "pickleflow-gradle-plugin", path: "jvm/tools/gradle-plugin", role: "Gradle plugin running PickleFlow's polyglot Jandex+ASM indexer with WorkerExecutor isolation" },
          { artifact: "pickleflow-maven-plugin", path: "jvm/tools/maven-plugin", role: "Maven plugin running PickleFlow's polyglot Jandex+ASM indexer (index & index-main goals)" },
          { artifact: "pickleflow-intellij-java", path: "jvm/tools/intellij-java", role: "IntelliJ plugin linking Java glue, step usages, and unused-glue inspections" },
          { artifact: "pickleflow-website", path: "website", role: "Violet Cloud static website bundle, CodeMirror playground & README generator" }
        ]
      }
    ],
    quickStart: {
      publishLocal: `git clone ${repoUrl}.git
cd pickleflow
./gradlew publishToMavenLocal`,
      gradleMavenLocal: `// settings.gradle.kts
pluginManagement {
    repositories {
        mavenLocal()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenLocal()
        mavenCentral()
    }
}`,
      gradleStandalone: `plugins {
    java
    id("io.github.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-standalone-junit5")
}

tasks.test {
    useJUnitPlatform()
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
        <artifactId>pickleflow-starter-standalone-junit5</artifactId>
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
    id("io.github.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-spring-boot-junit5")
    testImplementation("${group}:pickleflow-starter-spring-boot-test")
}

tasks.test {
    useJUnitPlatform()
}`,
      gradleMicronaut: `plugins {
    java
    id("io.github.pickleflow") version "${version}"
}

dependencies {
    testImplementation(platform("${group}:pickleflow-bom:${version}"))
    testImplementation("${group}:pickleflow-starter-micronaut-junit5")
    testImplementation("${group}:pickleflow-starter-micronaut-test")
    testAnnotationProcessor("io.micronaut:micronaut-inject-java")
}

tasks.test {
    useJUnitPlatform()
}`,
      guiceScenariosExample: `public final class ShopModule extends AbstractModule {
    @Provides
    @Singleton
    PaymentGateway payments(Configuration configuration) {
        return new SandboxGateway(configuration.get("payments.url", String.class).orElseThrow());
    }
}

@GuiceScenarios(modules = ShopModule.class)
@Where("@checkout")
public class CheckoutSteps {
    private final Checkout checkout;  // made for the scenario, shared by its glue

    public CheckoutSteps(Checkout checkout) {
        this.checkout = checkout;
    }
}`,
      cdiScenariosExample: `@CdiScenarios(beanClasses = {Checkout.class, SandboxGateway.class}, alternatives = SandboxGateway.class)
@Where("@checkout")
public class CheckoutSteps {
    private final Checkout checkout;

    @Inject
    public CheckoutSteps(Checkout checkout) {
        this.checkout = checkout;
    }
}`,
      springScenariosExample: `@SpringScenarios
@Where("@checkout")
@SpringBootTest(classes = BookstoreApplication.class, properties = "bookstore.currency=EUR")
public class CheckoutSteps {
    @MockitoBean PaymentGateway payments;
    @Autowired Checkout checkout;

    @Given("payments are declined")
    public void paymentsDeclined() {
        when(payments.charge(any())).thenReturn(Charge.DECLINED);
    }
}

public class ReceiptSteps {
    private final PaymentGateway payments;  // the same mock, from the scenario's context

    public ReceiptSteps(PaymentGateway payments) {
        this.payments = payments;
    }
}`,
      micronautConfiguredByExample: `public static final class BookstoreMicronautConfigurer implements Configurer {
    @Override
    public void configure(ConfigurationScope scope) {
        MicronautContextConfigurer.builder()
                .environments("bookstore")
                .property("bookstore.currency", "EUR")
                .build()
                .configure(scope);
    }
}

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@ConfiguredBy(BookstoreMicronautConfigurer.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface WithBookstoreMicronaut {}`,
      micronautScenariosExample: `@MicronautScenarios
@Where("@checkout")
@MicronautTest
@Property(name = "bookstore.currency", value = "EUR")
public class CheckoutSteps {
    @Inject Checkout checkout;

    @MockBean(CatalogPrices.class)
    PriceList prices() {
        return title -> new BigDecimal("12.90");
    }

    @When("I check out {string}")
    public void checkOut(String title) {
        checkout.add(title);
    }
}

public class ReceiptSteps {
    private final PriceList prices;  // the mock, from the scenario's context

    public ReceiptSteps(PriceList prices) {
        this.prices = prices;
    }
}`,
      featureExample: example.feature,
      stepsExample: example.steps.java,
      ownerExample: example.owner,
      retryExample: example.retry,
      retryPolicyExample: example.retryPolicy,
      // The command line and MCP server: built from source until the first release attaches its zip
      cliBuild: `./gradlew :pickleflow-cli:installDist
# the command is now tools/cli/build/install/pickleflow-cli/bin/pickleflow`,
      mcpClaudeCode: "claude mcp add pickleflow -- pickleflow -C /path/to/your/project mcp",
      mcpConfig: `{
  "mcpServers": {
    "pickleflow": {
      "command": "pickleflow",
      "args": ["-C", "/path/to/your/project", "mcp"]
    }
  }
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
            "Runs ./gradlew check (excluding IntelliJ checks) across all library, indexer, Gherkin, WasmGC browser/Node IT, starter, integration-test, and website modules, failing when the tests run less than 80% of the lines the push or pull request adds or changes; uploads JaCoCo aggregated coverage, test reports on failure, and the static website bundle artifact."
        },
        {
          id: "intellij-plugins",
          name: "IntelliJ Plugins (Check, IT & Verifier)",
          environment: "Ubuntu · Java 21 (Temurin)",
          summary:
            "Runs check, integrationTest, and verifyPlugin for both :pickleflow-intellij-gherkin and :pickleflow-intellij-java against IntelliJ Platform 2024.3 and 2025.2, with each plugin's 80% new-code coverage gate over its unit and IDE tests, uploading verifier reports."
        },
        {
          id: "qodana",
          name: "Qodana",
          environment: "Ubuntu · Java 21 · jetbrains/qodana-jvm-community:2025.2",
          summary:
            "Runs JetBrains Qodana static analysis with the qodana.recommended profile (qodana.yaml); ./gradlew qodana runs the same locally, and the repository's pre-push hook (.githooks) runs it before every push."
        },
        {
          id: "cucumber-compatibility",
          name: "Cucumber Compat Matrix",
          environment: "Ubuntu · Java 21 (Temurin) · Maven Local",
          summary:
            "Publishes PickleFlow artifacts to Maven Local and executes upstream cucumber/cucumber-jvm examples and integration suites on both Cucumber 7.20.1 + JUnit 5.10.2 (JUnit 5, JUnit 4, CLI, Spring, Guice, and Jakarta CDI) and Cucumber 8.1.0 + JUnit 6.1.3 (calculator, Spring, and Guice) via .github/compat/run-compat.sh."
        },
        {
          id: "cucumber-own-build",
          name: "Cucumber Own Build",
          environment: "Ubuntu · Java 21 (Temurin) · Maven · Docker",
          summary:
            "Runs a real project's own Maven build, its files unchanged, on Cucumber and then on PickleFlow through a CI-only Maven core extension (.github/compat/run-own-build.sh), and compares each scenario's status module by module but for the target's known differences: Decathlon/tzatziki (Cucumber 8, JUnit 6, Spring Boot 4, Testcontainers)."
        }
      ],
      compatMatrix: [
        "cucumber-jvm-calculator-junit5 (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-jvm-calculator-junit4 (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-jvm-calculator-cli (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-jvm-spring-junit5 (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-guice-integration (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-jakarta-cdi-example (cucumber 7.20.1 + junit 5.10.2)",
        "cucumber-jvm-8-calculator-junit6 (cucumber 8.1.0 + junit 6.1.3)",
        "cucumber-jvm-8-spring-junit6 (cucumber 8.1.0 + junit 6.1.3)",
        "cucumber-guice-8-junit6-integration (cucumber 8.1.0 + junit 6.1.3)"
      ],
      qualityStandards: [
        "Java 21 target with JPMS (module-info.java) and strict module boundary checks (verifyModuleBoundaries)",
        "JSpecify @NullMarked enforced at compile time by NullAway + ErrorProne (-Werror)",
        "Checkstyle 10.26.1 with zero warnings/errors and Javadoc -Xwerror",
        "No internal third-party implementation APIs (verifyNoInternalThirdPartyApis)",
        "JaCoCo 0.8.14 aggregated coverage of the published modules, measured by every test the build runs: unit tests, integration-test modules, the Cucumber parity run and the sample Gradle and Maven builds",
        "New code covered at 80% or more (verifyNewCodeCoverage): the lines changed since the upstream, or since the commit before a push in CI, locally and in CI",
        "Qodana before every push: ./gradlew check sets git's hooks to .githooks, whose pre-push hook runs ./gradlew qodana (needs the Qodana CLI)"
      ]
    },
    commands: [
      {
        title: "Full library, Wasm & website verification",
        command: "./gradlew check -x :pickleflow-intellij-gherkin:check -x :pickleflow-intellij-java:check"
      },
      {
        title: "Qodana, as CI runs it, natively (needs the Qodana CLI: brew install jetbrains/utils/qodana)",
        command: "./gradlew qodana"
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
      headline: "Specs your software has to pass.",
      lead:
        "Write behavior in plain Gherkin, wire it to your code, and check it on every run. Typed tags keep every team's specs consistent, and your AI assistant works from the same specs through an MCP server.",
      example: [
        { id: "feature", file: "checking-out.feature", language: "gherkin", code: example.feature },
        { id: "steps", file: "CheckoutSteps.java", language: "java", code: example.steps.java },
        { id: "owner", file: "Owner.java", language: "java", code: example.owner },
        { id: "tag", file: "Retry.java", language: "java", code: example.retry }
      ],
      run: "./gradlew test"
    },
    docs: [
      {
        title: "Architecture & Modules",
        repoPath: "docs/architecture.md",
        siteHref: `${repoUrl}/blob/main/docs/architecture.md`,
        summary: "Every module and how the layers fit.",
        description: "Layer overview and the complete module-by-module reference across the core, JVM host, adapters, starters, and tools."
      },
      {
        title: "Framework Integrations & Scoped Contexts",
        repoPath: "docs/frameworks.md",
        siteHref: `${repoUrl}/blob/main/docs/frameworks.md`,
        summary: "Spring Boot, Micronaut, TestNG, CDI, @ConfiguredBy.",
        description: "Starters for Spring Boot, Spring Boot Test, Micronaut, Micronaut Test, TestNG, and CDI, plus scoped contexts with @ConfiguredBy."
      },
      {
        title: "Extended Gherkin Specification",
        repoPath: "docs/extended-gherkin.md",
        siteHref: "extended-gherkin.html",
        summary: "Tags, DocStrings, dialects, queries.",
        description: "Complete syntax, @Meta tag schemas, strict/required tags, DocStrings, dialects, parameter types, and queries."
      },
      {
        title: "Migrating from Cucumber-JVM",
        repoPath: "docs/cucumber-migration.md",
        siteHref: "cucumber-migration.html",
        summary: "Run Cucumber glue on PickleFlow.",
        description: "5-minute Gradle and Maven guide to running existing Cucumber-Java suites on PickleFlow with pickleflow-compat-cucumber-runtime."
      },
      {
        title: "Interchange Formats",
        repoPath: "docs/interchange-formats.md",
        siteHref: `${repoUrl}/blob/main/docs/interchange-formats.md`,
        summary: "The JSON the CLI and MCP server read.",
        description: "The language-neutral vocabulary and diagnostics formats producers write and the CLI and MCP server read: schemas, locations, codes, and versioning."
      },
      {
        title: "Agent & Contributor Engineering Rules",
        repoPath: "docs/agent-instructions.md",
        siteHref: `${repoUrl}/blob/main/docs/agent-instructions.md`,
        summary: "How the codebase is built.",
        description: "Module boundary rules, centralized version catalog, JPMS, NullAway, ErrorProne, Checkstyle, and Javadoc conventions."
      }
    ]
  };
}
