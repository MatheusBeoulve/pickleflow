# PickleFlow

<p align="center">
  <img src="docs/assets/logo-horizontal.svg" alt="PickleFlow Logo" width="480">
</p>

[![Java 21+](https://img.shields.io/badge/Java-21%2B-blue.svg)](#building--testing)
[![WebAssembly GC](https://img.shields.io/badge/WebAssembly-TeaVM%20Wasm%20GC-654FF0.svg)](#4-typescript--webassembly-pickleflowgherkin-wasm)
[![JPMS](https://img.shields.io/badge/JPMS-Modular-orange.svg)](#module-architecture)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

**PickleFlow** is an **Extended Gherkin syntax, model, JVM, and WebAssembly toolkit** paired with minimal, portable workflow and compile-time processor API contracts.

Standard Gherkin works out of the box—Extended Gherkin features (`# extended: true`, typed `@Meta` annotation tags, `{ ... }` objects, multi-feature files, `${...}` placeholders, `#{...}` expressions, and structural queries) are strictly opt-in. You can adopt the parser, error-tolerant editor engine, formatter, surgical refactoring API, or WebAssembly bundle standalone today—for linters, formatters, IDEs, LSP servers, web editors, or AI-agent/MCP tools—without changing your existing test runner.

---

## What PickleFlow Provides Today

- **Lossless, Error-Tolerant Syntax Engine (`pickleflow-gherkin-syntax`)**:
  - `GherkinLexer` is lossless, never throws, and bit-packs restartable editor state into an `int`.
  - `GherkinSyntaxParser` produces a lossless `SyntaxTree` (with `O(log n)` `tokenAt` / `nodesAt` binary search) or streams directly into an external `TreeSink` (such as an IDE PSI builder).
  - `GherkinLanguage` computes and caches diagnostics (syntax, `@Meta` tag schema rules, DocString validation, outline parameters, `StepMatcher` step checking, lints), semantic highlights, document outlines/folds/run targets, completions, hovers, and quick fixes—all on broken, in-progress text.
  - `GherkinFormatter` formats both valid and broken syntax trees with aligned tables, wrapped tags, and pluggable `DocStringLanguage` formatting.
- **Standard Gherkin Library & Surgical Edits (`pickleflow-gherkin`)**:
  - `DefaultGherkin` (`Gherkin` facade) parses single or multi-feature files, writes canonical Gherkin, expands Scenario Outlines (`Outlines`), interpolates `${...}` placeholders and `#{...}` expressions (`DefaultInterpolator`), and filters scenarios with the PickleFlow Query Language (`@Smoke AND @Retry(maxAttempts >= 2)`).
  - `GherkinDocument` performs immutable, text-preserving surgical edits (`FeatureEdit`, `RuleEdit`, `BackgroundEdit`, `ScenarioEdit`, `StepEdit`, `ExamplesEdit`, `editScenarios`) and emits minimal, non-overlapping `List<TextEdit>` diffs so untouched formatting and comments stay intact.
- **Vocabulary as Plain Data (`pickleflow-gherkin-model`)**:
  - `GherkinVocabulary` and `Vocabularies` represent dialects (`en`, `es`, `pt`), `TagType` schemas, `StepType` / `ParameterType` schemas, DocString content types, and `ValueSyntax` delimiters as plain maps/lists with untrusted-input bounds (`MAX_DEPTH`, `MAX_ENTRIES`, `MAX_TEXT`), without bundling a JSON parser in core.
- **Zero-Class-Loading JVM Bridge (`pickleflow-gherkin-jvm`)**:
  - `ClassFileTagTypes` and `ClasspathVocabulary` scan `@Meta` annotations from bytecode via ClassGraph without loading user classes, with ~2 ms SHA-256 classpath fingerprinting (`fingerprint`, `scanIfChanged`, LRU `cached`).
  - `TagBinder` binds tags to Java `@Meta` annotation instances using the exact same `TagValues` rules editors check; `MetaQueries` adds typed annotation predicates.
- **WebAssembly GC Bundle (`@pickleflow/gherkin-wasm`)**:
  - TeaVM compiles the portable core (`pickleflow-gherkin-api`, `pickleflow-gherkin-syntax`, `pickleflow-gherkin`, `pickleflow-expression-api`) to a ~669 KB `.wasm` module with TypeScript declarations (`pickleflow-gherkin.d.ts`) and an ES module wrapper (`pickleflow-gherkin.mjs`) for browsers, VS Code extensions, and Node.
- **Platform & Processor Contracts (`pickleflow-platform-api`, `pickleflow-processor-api`, `*-api`)**:
  - Minimal, TeaVM-portable contracts for composable `Suite` / `SuiteFactory` / `Node` / `Invocation` / `Middleware` / `Context` execution, `EventPublisher` / `EventSource` telemetry, `Configuration`, `ExpressionEngine`, `ObjectFactory`, and compile-time APT annotations (`@Group`, `@Glue`, `@GlueScanPackage`, `@Where`, `@Step`, `@Around`, `@OnEvent`, `Converter`s).

---

## Extended Gherkin Syntax

PickleFlow reads standard Gherkin unchanged and adds opt-in typed extensions (`# extended: true`). See [docs/extended-gherkin.md](docs/extended-gherkin.md) for the full specification.

```gherkin
# extended: true
# language: en
@Epic("Payments")
@Owner(
  team = "checkout-core",
  slack = "#payments-alerts",
  tier = 1
)
Feature: Resilient Card Checkout
  As a shopper
  I want card payments to recover from transient gateway timeouts

  @Smoke
  @Retry(maxAttempts = 3, delayMs = 250)
  @Owners([{ name = 'Roberto da Silva', access = FULL }])
  Scenario: Recover from a single gateway timeout
    Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
    And a cart for customer "#{#scenario.name}" with total 149.99
    When the customer submits payment with payload:
      """json
      { "currency": "${checkout.currency:USD}", "amount": 149.99 }
      """
    Then the payment status should be "AUTHORIZED"
```

---

## Quick Start Examples

### 1. Editor & Static Analysis (`pickleflow-gherkin-syntax`)

Analyze incomplete or valid Gherkin text without constructing a runtime model or touching reflection:

```java
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Completions;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.SyntaxTree;

import java.util.List;

TagType retry = new TagType(
        "com.example.Retry", "Retry", List.of(), "Retry policy",
        List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
        List.of(TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3)));

GherkinLanguage language = GherkinLanguage.builder()
        .tagTypes(List.of(retry))
        .stepTypes(List.of(StepType.of("steps.pay", StepType.Kind.WHEN, "the customer pays {int}")))
        .strictTags(true)
        .build();

SyntaxTree tree = language.parse(sourceText);
List<Diagnostic> diagnostics = language.diagnostics(tree);
List<Completions.Item> completions = language.complete(tree, cursorOffset);
List<QuickFixes.Fix> fixes = language.quickFixes(tree);
String formatted = language.format(tree);
```

### 2. Parsing, Querying & Surgical Refactoring (`pickleflow-gherkin`)

```java
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.edit.GherkinDocument;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.syntax.TextEdit;

import java.util.List;

Gherkin gherkin = DefaultGherkin.standard();

// Parse, expand outlines, and filter with the query language
List<Feature> features = gherkin.parse(sourceText, null);
List<Scenario> criticalRetries = gherkin.scenarios(features, "@Smoke AND @Retry(maxAttempts >= 2)");

// Surgical, comment-preserving edits returning minimal TextEdits
GherkinDocument updated = GherkinDocument.parse(sourceText)
        .editScenarios("@Smoke", scenario -> scenario
                .putTag("@Retry(maxAttempts = 3)")
                .editStep(0, step -> step.setCell(1, 0, "SUB-PRO-2")));

String newText = updated.text();
List<TextEdit> minimalEdits = updated.edits();
```

### 3. JVM `@Meta` Tag Schemas & Binding (`pickleflow-gherkin-jvm`)

Define typed tags as standard Java annotations and scan them directly from bytecode without class-loading user code:

```java
import io.pickleflow.gherkin.jvm.ClasspathVocabulary;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(description = "Retry policy", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int maxAttempts() default 3;
    long delayMs() default 250L;
}

// Fast (~2 ms) fingerprinted scan of classpath @Meta types
ClasspathVocabulary.Scan scan = ClasspathVocabulary.cached();

// Bind a parsed Tag back into a typed Retry annotation instance
Retry retry = TagBinder.bind(Retry.class, parsedTag);
int attempts = retry.maxAttempts();
```

### 4. TypeScript / WebAssembly (`@pickleflow/gherkin-wasm`)

After building `pickleflow-gherkin-wasm`, `target/wasm/` contains the ES module, `.wasm` binary, and `.d.ts` definitions:

```ts
import { loadPickleFlow } from "./pickleflow-gherkin.mjs";

const runtime = await loadPickleFlow();
const session = runtime.create(vocabularyFromJsonParse, {
  strictTags: true,
  allowFlags: true,
  strictTagsSeverity: "WARNING",
});

const analysis = session.analyze(sourceText); // diagnostics, highlights, outline, docStrings, values, parameters
const completions = session.complete(sourceText, cursorOffset);
const formatted = session.format(sourceText);

const doc = session.document(sourceText).editScenarios("@Smoke", (s) => s.putTag("@Retry(3)"));
const edits = doc.edits(); // minimal TextEdit[]
```

---

## Module Architecture

Currently the workspace builds **24 Maven projects** under [pom.xml](pom.xml) (core APIs, Gherkin/Wasm stack, `pickleflow-platform`, `pickleflow-processor`, `pickleflow-junit-jupiter`, `pickleflow-lang/pickleflow-en`, `pickleflow-extensions/pickleflow-picocontainer`, `pickleflow-starters/pickleflow-starter`, and `pickleflow-tests/pickleflow-starter-test`). The architecture strictly enforces acyclic dependencies and keeps the portable core free of reflection, `ServiceLoader`, `ClassGraph`, files, threads, and SLF4J.

### Extended Gherkin & WebAssembly Toolkit (Complete)

| Module | Artifact ID | Responsibility |
| :--- | :--- | :--- |
| **Model** | `pickleflow-gherkin-model` | Pure AST (`Feature`, `Rule`, `Background`, `Scenario`, `StepNode`, `Tag`, `DataTable`, `DocString`), dialects (`en`/`es`/`pt`), `@Meta` / `TagType` / `TagValues`, `StepType` / `ParameterType`, `ValueSyntax`, the Query Language (`Queries`, `QueryExpression` / `QueryExpressions` / `QueryTarget`, fluent `FeatureQuery` / `ScenarioQuery` / `TagQuery`), and bounded `Vocabularies` codec. |
| **Gherkin API** | `pickleflow-gherkin-api` | `Gherkin` facade, `DocStringLanguage` / `DocStringLanguages` SPI, `Interpolator`, and `TagTypeReaderContract`. |
| **Syntax & Editor** | `pickleflow-gherkin-syntax` | Restartable `GherkinLexer`, `GherkinSyntaxParser` (`SyntaxTree` / `TreeSink`), `GherkinLanguage`, `StepMatcher`, `MetaTagValidator`, `GherkinFormatter`, `TextEdit`, `Completions`, `Hovers`, `QuickFixes`, `Highlights`, `DocumentOutline`, and `Lints`. |
| **Standard Library** | `pickleflow-gherkin` | `DefaultGherkin`, `GherkinParser`, `GherkinWriter`, `GherkinDocument` (surgical edits), `Outlines`, and `DefaultInterpolator` (queries delegate to `pickleflow-gherkin-model`). |
| **JVM Bridge** | `pickleflow-gherkin-jvm` | `ClassFileTagTypes` (ClassGraph bytecode scanning), `ClasspathVocabulary` (SHA-256 fingerprint + LRU cache), `TagTypes`, `TagBinder`, and `MetaQueries`. |
| **WebAssembly** | `pickleflow-gherkin-wasm` | TeaVM Wasm GC export (`PickleFlowWasm`, `GherkinSession`, `WasmDocument`), ES module facade, TypeScript `.d.ts`, and interactive `sample.html` demo. |
| **Portability Gate** | `pickleflow-portability` | Build-time TeaVM Wasm GC compilation + Node execution check (`PortableCore`) verifying all portable APIs and Gherkin modules remain Wasm-safe. |

### Core Reflection & Platform Contracts (API Contracts Ready)

| Module | Artifact ID | Responsibility |
| :--- | :--- | :--- |
| **Reflect API** | `pickleflow-reflect-api` | `@AliasFor` annotation contract. |
| **Reflect** | `pickleflow-reflect` | Cached annotation reflection, transitive meta-annotation lookup, `@AliasFor` merging/synthesis, and hierarchy traversal. |
| **Config API** | `pickleflow-config-api` | `Configuration` and URI-addressed `ConfigurationSource` contracts. |
| **Expression API** | `pickleflow-expression-api` | `ExpressionEngine`, `ExpressionContext`, and `ExpressionException`. |
| **Injection API** | `pickleflow-injection-api` | Minimal scoped `ObjectFactory` and `InjectionException` contracts. |
| **Platform API** | `pickleflow-platform-api` | Composable `Suite` (`around`, `aroundWorker`, `aroundEach`), `SuiteFactory` (`serial`, `parallel`, `pool`), `Node`, `Invocation`, `Middleware`, `Context`, `Status`, `Event`, `EventPublisher`, and `EventSource`. |
| **Processor API** | `pickleflow-processor-api` | Compile-time APT annotations (`@Group`, `@Glue`, `@GlueScanPackage`, `@Where`, `@Step`, `@Around`, `@OnEvent`, `@ParameterType`, `@DataTableType`, `@DocStringType`), `Specification` (`SpecificationProvider` SPI), `SpecificationEvent`, `UndefinedStepException`, `Converter`s, `GlueProvider`, `GlueDefinition`, `StepCall`, and `ScopeTarget` (depends on `pickleflow-gherkin-model`, `pickleflow-gherkin-api`, `pickleflow-platform-api`). |
| **Platform** | `pickleflow-platform` | Default execution runtime (`DefaultSpecificationBuilder`, `DefaultSpecificationProvider`, indexed/cached `GherkinSuiteAssembler` with O(1) literal dispatch and kind-partitioned `StepMatcher`s, `DefaultSuite`, `DefaultSuiteFactory`, `DefaultEventBus`, `PropertiesConfiguration`, recursive file/folder `FeatureLoader`, `ObjectFactories`, and `PickleFlowRunner`). |
| **Processor** | `pickleflow-processor` | Zero-reflection Java 21 Palantir JavaPoet annotation processor generating `$<Owner>_Glue$` (`GlueProvider`) files that wire their own `@Around` methods, glue scopes and `@OnEvent` subscriptions onto the runtime's tree through `platform-api` (with `@Where` queries parsed once into constants), `$<Meta>_TagConverter$` records in each owner's package, `META-INF/services` registrations, and compile-time expression/query diagnostics. |
| **JUnit Engine** | `pickleflow-junit-jupiter` | Native JUnit Platform `TestEngine` (`PickleFlowTestEngine`) discovering methods annotated with its `@ExecutableSpecification` (no-arg factories returning `Stream<Node>`) and executing `DefaultSuite` trees under JUnit 5/Surefire/IDE runners. |
| **English Annotations** | `pickleflow-en` | English `@Given`, `@When`, `@Then`, `@And`, `@But` annotations built on `@Step`. |
| **PicoContainer** | `pickleflow-picocontainer` | PicoContainer-backed scoped `ObjectFactory` (`PicoObjectFactory`) discovered via `ServiceLoader`. |
| **Starter** | `pickleflow-starter` | Zero-code dependency bundle exposing only `pickleflow-platform-api`, `pickleflow-processor-api`, `pickleflow-en`, and `pickleflow-junit-jupiter` (for `@ExecutableSpecification`) at compile time while keeping `pickleflow-platform` and `pickleflow-picocontainer` at `runtime` scope (`pickleflow-processor` belongs in `annotationProcessorPaths` / `testAnnotationProcessor`). |
| **Starter Test** | `pickleflow-starter-test` | End-to-end verification suite consuming `pickleflow-starter` and executing specs via `PickleFlowTestEngine` and `PickleFlowRunner`. |

---

## Project Status & Roadmap

- **Implemented & Verified:** The Extended Gherkin stack (`pickleflow-gherkin-model` through `pickleflow-gherkin-jvm` and `pickleflow-gherkin-wasm`), `pickleflow-reflect*`, all platform/processor API contracts (`*-api`), `pickleflow-platform`, compile-time APT (`pickleflow-processor`), `pickleflow-junit-jupiter`, `pickleflow-en`, `pickleflow-picocontainer`, `pickleflow-starter`, and `pickleflow-starter-test` are built and verified with **JUnit**, **Node Wasm**, and the **TeaVM portability check**, compiled under Error Prone + NullAway (`OnlyNullMarked`, JSpecify) and strict JPMS.
- **Planned / Queued Next:** Modules currently present as design-intent READMEs in the repository ([`pickleflow-bom`](pickleflow-bom/README.md), [`pickleflow-lang`](pickleflow-lang/README.md), [`pickleflow-lsp`](pickleflow-lsp/README.md), [`pickleflow-intellij-plugin`](pickleflow-intellij-plugin/README.md), [`pickleflow-extensions`](pickleflow-extensions/README.md), [`pickleflow-starters/pickleflow-spring-starter`](pickleflow-starters/pickleflow-spring-starter/README.md), and the remaining [`pickleflow-tests`](pickleflow-tests/README.md) suites). See [plans/README.md](plans/README.md) and [docs/architecture.md](docs/architecture.md) for the architecture and roadmap.

---

## Building & Testing

**Prerequisites:** Java 21+, Node.js (on `PATH` for Wasm & portability tests), and Maven Wrapper (`./mvnw`).

```bash
# Run full offline build, JUnit tests, TeaVM Wasm build, portability check, and Node tests
./mvnw -o clean test

# Build and test without running Node (still compiles Wasm bundles)
./mvnw -o test -Dportability.run.skip=true -Dwasm.test.skip=true

# Test a single module and its upstream dependencies
./mvnw -o test -pl pickleflow-gherkin-syntax -am
```

## License

PickleFlow is licensed under the [Apache License, Version 2.0](LICENSE).
