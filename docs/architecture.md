# Architecture

## Summary

PickleFlow is a platform for executable specifications. Its objective is to make specifications expressive enough to describe a behavior completely, and to surround them with a platform that understands them and lets each team choose how to run them.

A behavior is written once. From then on, any client can find it, check it, explain it, query it, change it and run it: a build, a terminal, an editor (desktop IDE or web/VS Code via WebAssembly), or an AI agent connected through the Model Context Protocol (MCP). Behavior-driven development becomes a direct path from an idea to a working application, whether the next step is taken by an engineer or by an agent working alongside one.

This document describes the architecture at the level of ideas: what the parts are, how dependencies flow, and why the platform separates syntax from the standard specification library.

## Contents

* [Key terms](#key-terms)
* [Principles](#principles)
* [From idea to application](#from-idea-to-application)
* [The shape of the platform](#the-shape-of-the-platform)
* [Specifications](#specifications)
* [Understanding and vocabulary as data](#understanding-and-vocabulary-as-data)
* [Execution](#execution)
* [Clients](#clients)
* [The MCP server](#the-mcp-server)
* [Extending the platform](#extending-the-platform)

---

## Key terms

Each term has one meaning throughout this document.

| Term | Meaning |
|---|---|
| **Specification** | A behavior written down so that people can read it and the platform can run it |
| **Syntax Tree** | The lossless, error-tolerant parse tree (`SyntaxTree` / `TreeSink`) that keeps every character and token, broken text included |
| **Model** | The immutable semantic form (`Feature`, `Scenario`, `StepNode`, `Tag`) built by the standard library from valid specifications |
| **Vocabulary** | The plain-data schema (`GherkinVocabulary`) describing a project's dialects, typed tags, step definitions, parameter types, DocString content types, value delimiters, and known variables |
| **Implementation** | The code that a specification is connected to and that makes it run |
| **Capability** | Something the platform can do with a specification: discover, understand, query, change, run or observe it |
| **Client** | A way into the platform for people or agents: the build, the terminal, an editor or the MCP server |
| **Engine** | What executes a specification, chosen by the team |
| **Extension** | An optional module implementing core contracts (e.g. a DocString validator, dialect provider, expression language, or engine) |

---

## Principles

PickleFlow rests on five principles. The first three come directly from its objective: what a specification is, what the platform does with it, and who decides how it runs. The last two describe how the platform is built so that the first three hold for every client and every extension.

1. **The specification is the source of truth.** A behavior is defined once, in a specification that people can read and that is complete enough to run. The implementation and the results of running it are always measured against the specification.
2. **The platform understands specifications.** Specifications are understood structurally rather than by brittle regular expressions, both while broken in an editor and as a semantic model at runtime.
3. **Teams choose how to run.** Where specifications come from, how they connect to their implementation, what runs them and where the results go are decisions for each team. Any of these can change without changing the specifications.
4. **One capability, every client.** The core language engine is portable across the JVM and WebAssembly, and consumes project metadata as plain data, so specifications behave identically in builds, CLI tools, IDEs, browsers, VS Code, and MCP servers.
5. **A small core with open edges.** Core modules depend downward only on contracts and never on extensions or reflection/logging/JSON-parser frameworks. Choices are plugged in explicitly or supplied at the edges.

---

## From idea to application

PickleFlow supports every stage of the behavior-driven development cycle, for engineers and agents alike.

```
  Idea ──► Specify ──► Get feedback ──► Implement ──► Verify ──► Evolve
             ▲                                                     │
             └───────────────────────── refine ────────────────────┘
```

| Stage | What happens | What the platform provides |
|---|---|---|
| **Specify** | A behavior is written down | Extended Gherkin syntax (typed tags, implicit `{ ... }` objects, arrays, placeholders, expressions, multi-feature files) |
| **Get feedback** | The specification is refined | Lossless editor checks, lints, completions, hovers, quick fixes, and step matching—on JVM or in WebAssembly |
| **Implement** | The implementation is written | Glue schemas (`StepType` / `ParameterTypeSchema`) link steps to code and flag missing or mismatched implementations |
| **Verify** | The specifications run | The same specification runs from any client, in the way the team has chosen |
| **Evolve** | The system changes | Specifications can be queried structurally and rewritten surgically (`TextEdit`s) while preserving surrounding text and formatting |

An engineer moves through this cycle with an editor and a build. An agent moves through the same cycle, with the same capabilities, through CLI or MCP.

---

## The shape of the platform

The platform has a strict, acyclic dependency direction from clients and host bridges down into a portable core. Extensions implement core contracts at the edges and are never depended upon by core modules or by one another.

```
  ┌────────────────────────────────────────────────────────────────────────────┐
  │ Clients          Build · Terminal (CLI) · IDEs (PSI) · LSP · VS Code / Web │
  └──────────────┬───────────────────────────┬──────────────────────────┬──────┘
                 │ (JVM classpath / PSI)     │ (LSP / CLI / MCP)        │ (Wasm / JSON)
                 ▼                           │                          ▼
  ┌──────────────────────────┐               │           ┌─────────────────────────────┐
  │ JVM Bridge               │               │           │ WebAssembly Bridge          │
  │ (pickleflow-gherkin-jvm) │               │           │ (pickleflow-gherkin-wasm)   │
  │ ClassGraph · @Meta bind  │               │           │ TeaVM Wasm GC · JS / TS API │
  │ Fingerprint & LRU cache  │               │           │ Reads JSON.parse vocab data │
  └──────────────┬───────────┘               │           └──────────────┬──────────────┘
                 │                           ▼                          │
  ┌──────────────┼──────────────────────────────────────────────────────┼──────────────┐
  │ Portable Core│  (compiles cleanly to both JVM bytecode and WebAssembly GC)         │
  │              │                                                      │              │
  │              │   ┌───────────────────────────────────────────────┐  │              │
  │              │   │ Standard Library  (pickleflow-gherkin)        │◄─┘              │
  │              │   │ Model parser/writer · DefaultGherkin          │                 │
  │              │   │ Outline expansion · Value interpolation       │                 │
  │              │   │ Surgical text edits (GherkinDocument)         │                 │
  │              │   └───────────────────────┬───────────────────────┘                 │
  │              │                           ▼                                         │
  │              │   ┌───────────────────────────────────────────────┐                 │
  │              │   │ Syntax & Analysis  (pickleflow-gherkin-syntax)│                 │
  │              │   │ Lexer · Error-tolerant parser · TreeSink      │                 │
  │              │   │ Diagnostics · Lints · Highlights · Completions│                 │
  │              │   │ Hovers · Quick fixes · StepMatcher · Formatter│                 │
  │              │   └───────────────────────┬───────────────────────┘                 │
  │              │                           ▼                                         │
  │              ▼   ┌───────────────────────────────────────────────┐                 │
  │              └──►│ Contracts  (pickleflow-gherkin-api)           │◄────────────────┼─── Extensions
  │                  │ Gherkin facade · Interpolator                 │                 │    Sources · Content (DocStringLanguage)
  │                  │ DocStringLanguage contract                    │                 │    Dialects · Expressions · Engines · Reporting
  │                  └───────────────────────┬───────────────────────┘                 │    (depend only on Core contracts, never siblings)
  │                                          ▼                                         │
  │                  ┌───────────────────────────────────────────────┐                 │
  │                  │ Model & Vocabulary (pickleflow-gherkin-model) │                 │
  │                  │ Feature/Tag model · TagType · TagValues       │                 │
  │                  │ StepType · ParameterTypeSchema · Dialects     │                 │
  │                  │ GherkinVocabulary · Vocabularies · Queries    │                 │
  └──────────────────┴───────────────────────────────────────────────┴─────────────────┘
```

### Modules

Every module enabled in the parent POM, from the bottom up. Each one depends only on the modules listed before it.

| Module | Role | Depends on |
|---|---|---|
| `pickleflow-annotation-api` | `@AliasFor` annotation composition contract | — |
| `pickleflow-reflect` | Cached annotation reflection: meta-annotations, `@AliasFor` merging, hierarchies, generics | annotation-api |
| `pickleflow-injection-api` | `ObjectFactory` dependency-injection contract | — |
| `pickleflow-expression-api` | `ExpressionEngine` / `ExpressionContext` contracts for `#{...}` | — |
| `pickleflow-config-api` | `Configuration` / `ConfigurationSource` contracts | — |
| `pickleflow-gherkin-model` | Immutable model, tag and step schemas, dialects, query language, `GherkinVocabulary` | — |
| `pickleflow-platform-api` | Execution contracts: `Suite`, `SuiteFactory`, `Node`, `Invocation`, `Middleware`, events | config-api, expression-api, injection-api |
| `pickleflow-gherkin-api` | `Gherkin` facade, `Interpolator`, `DocStringLanguage` | gherkin-model, expression-api |
| `pickleflow-processor-api` | Glue annotations (`@Glue`, `@Step`, `@ParameterType`, …) and `CompiledFeature` / `FeatureBuilder` for generated code | gherkin-model, gherkin-api, platform-api, annotation-api |
| `pickleflow-gherkin-syntax` | Lossless lexer and parser, editor analysis | gherkin-api |
| `pickleflow-gherkin` | Standard library: model parser and writer, outlines, interpolation, `GherkinDocument` edits | gherkin-api, gherkin-syntax |
| `pickleflow-gherkin-jvm` | JVM bridge: classpath vocabulary scanning, fingerprint cache, `TagBinder` | gherkin-api, reflect, ClassGraph |
| `pickleflow-gherkin-wasm` | WebAssembly bridge (TeaVM) with a JS / TS API | gherkin |
| `pickleflow-portability` | Build-time check that the APIs compile to WebAssembly and behave the same under Node | the API modules and gherkin |

The annotation processor, the runtime, the JUnit engine, the CLI, the LSP server and the IDE plugin are not modules yet.

### Why both a lossless syntax tree and a standard library exist

PickleFlow deliberately separates text-level editor syntax from semantic model operations:

* **Lossless Syntax Tree (`pickleflow-gherkin-syntax`)**: Objectively superior for interactive authoring, error recovery, and tool fidelity. Every character of the source text—whitespace, comments, broken tags, unclosed strings or DocStrings—is preserved in `SyntaxTree` tokens, or streamed directly into an external IDE AST (such as IntelliJ `PsiBuilder`) via `TreeSink`. It computes diagnostics, highlights, completions, hovers, quick fixes, formatting, and surgical `TextEdit`s on incomplete files without constructing or mutating a runtime feature model.
* **Standard Gherkin Library (`pickleflow-gherkin`)**: Essential as the standalone semantic library built on top of `pickleflow-gherkin-syntax`. Once a specification is read into the immutable `Feature`/`Scenario` model, applications, test runners, CLIs, and MCP tools use `pickleflow-gherkin` to query scenarios (`@Smoke AND @Retry(maxAttempts >= 2)`), expand Scenario Outlines, interpolate `${...}` placeholders and `#{...}` expressions, format canonical feature files, and apply safe high-level mutations through `GherkinDocument` (which computes minimal `TextEdit`s against the underlying `SyntaxTree` so untouched lines and comments remain intact).

Together, they avoid maintaining two separate parsers (`D1`): the semantic parser validates and assembles the `Feature` model from the same lossless grammar that editors use while typing.

---

## Specifications

*Principle 1: the specification is the source of truth.*

See [Extended Gherkin](extended-gherkin.md) for the language specification.

* **Context, not just steps.** Specifications carry structured metadata through typed tags and implicit `{ ... }` objects, validated against schemas and bound into runtime code.
* **Data travels with the behavior.** Scenario Outlines, placeholders, expressions, DataTables, and DocStrings keep test inputs and payloads readable alongside the behavior.
* **Faithful, surgical edits.** Both `GherkinFormatter` and `GherkinDocument` emit minimal `TextEdit`s grounded in the lossless syntax tree, so tools and AI agents can update specifications without reformatting unrelated sections.
* **Written in the team's language.** Built-in dialects and schema-level tag aliases let teams work across spoken languages with consistent semantics.

---

## Understanding and vocabulary as data

*Principle 2: the platform understands specifications — and Principle 4: every client shares the same rules.*

Historically, JVM tools understood a project by loading user classes and running reflection inside the parser/validator itself. That fails in out-of-process editors, on uncompiled IDE buffers, and inside WebAssembly runtimes.

PickleFlow solves this with **Vocabulary as plain data** (`GherkinVocabulary`):

* All project knowledge required to analyze and author `.feature` files is represented as immutable plain-data records in `pickleflow-gherkin-model` (`Vocabularies` maps them to and from plain maps and lists without bundling a JSON parser in the core):
  * **Dialects** (`GherkinDialects`): active spoken-language keywords;
  * **Tag schemas** (`TagType`, `TagAttribute`, `AttributeType`, checked by shared `TagValues`): allowed targets, repeatability, deprecation, aliases, defaults, enums, and nested object types;
  * **Glue schemas** (`StepType`, `ParameterTypeSchema`): step keywords, Cucumber Expressions or regex patterns, expected DataTable/DocString arguments, parameter metadata, descriptions, and deprecation notices — enabling portable `StepMatcher` validation, argument highlights, step completions, and hovers without running step-discovery reflection in the editor;
  * **Authoring environment**: known DocString content types (`docStringTypes`), `ValueSyntax` delimiters, known placeholder/expression variables, and a source `Origin` fingerprint.
* **Each host supplies the vocabulary in its native way**:
  * **JVM tools & build (`pickleflow-gherkin-jvm`)** scan compiled bytecode (`ClassFileTagTypes`, ClassGraph), stamping a cheap directory/jar SHA-256 fingerprint (about half a millisecond on the test classpath, as measured in `ClasspathVocabularyTest`) (`ClasspathVocabulary.fingerprint` / `scanIfChanged` / LRU `cached`) so rescans occur only when the classpath changes. Annotation binding (`TagBinder`) happens at runtime using the exact same `TagValues` rules editors check.
  * **IDE plugins (e.g. IntelliJ)** build `GherkinVocabulary` directly from the IDE's PSI/class index, even before code compiles, and stream syntax trees via `TreeSink`.
  * **Web hosts, browsers & VS Code (`pickleflow-gherkin-wasm`)** pass the result of standard `JSON.parse(...)` into `pickleflow-gherkin.wasm` (TeaVM WebAssembly GC), validated against untrusted-input bounds.

Because every host feeds plain data into the same portable `pickleflow-gherkin-syntax` engine, a `.feature` file produces identical diagnostics (including configurable strict-tag severity), completions, hovers, quick fixes, highlights, and step matching whether edited in Java, an IDE, a browser, or VS Code.

---

## Execution

*Principle 3: teams choose how to run.*

Running a specification is a pipeline in which every stage is a choice:

```
  Discover ──► Understand ──► Select ──► Execute ──► Observe
```

| Stage | What happens |
|---|---|
| **Discover** | Specifications, configuration, vocabularies, and glue implementations are located by the host or runtime modules. |
| **Understand** | Specifications are parsed via the lossless tree into the semantic model and validated against the project's `GherkinVocabulary`. |
| **Select** | Scenarios are filtered using PickleFlow's metadata query language (`@Smoke AND @Retry(maxAttempts >= 2)`). |
| **Execute** | The chosen execution engine resolves outlines/placeholders/expressions, binds `@Meta` tags (`TagBinder`), invokes matching glue, and enforces policies. |
| **Observe** | Lifecycle events during a run are published for reporting and live IDE/agent feedback. |

Notice that glue discovery (scanning `@Step` / `@Given` methods) and execution engines live outside the core Gherkin libraries; editors receive only plain `StepType`/`ParameterTypeSchema` schemas when checking and completing steps.

---

## Clients

*Principle 4: one capability, every client.*

| Client | How it connects | Role |
|---|---|---|
| **Build / Runner** | JVM (`pickleflow-gherkin` + `pickleflow-gherkin-jvm`) | Runs specifications as part of CI/build verification |
| **Terminal (CLI)** | JVM (`pickleflow-gherkin` + `pickleflow-gherkin-jvm`) | Lists, validates, formats, queries, expands, and checks specs in scripts and CI |
| **JVM IDE (IntelliJ)** | JVM (`pickleflow-gherkin-syntax` + `TreeSink` + `pickleflow-gherkin-jvm`) | Streams PSI trees via `TreeSink`, derives `GherkinVocabulary` from IDE index, provides embedded DocString language injection |
| **LSP Server** | JVM (`pickleflow-gherkin-syntax` + isolated `ClasspathVocabulary.scan(roots)`) | Serves standard LSP editors using isolated root scanning and fingerprint caching |
| **VS Code & Web Editors** | WebAssembly (`pickleflow-gherkin-wasm`) | Runs portable syntax analysis, step matching, quick fixes, and `GherkinDocument` edits inside TS/JS via Wasm GC and `JSON.parse` vocabularies |
| **MCP server** | JVM / shared model & syntax APIs | Exposes read, search, analyze, quick-fix, surgical edit, and execution workflows to AI agents |

---

## The MCP server

The MCP server makes PickleFlow's understanding of specifications available to AI agents without duplicating language logic:

| MCP primitive | What PickleFlow exposes |
|---|---|
| **Resources** | Specifications, their `GherkinVocabulary`, structure, and run results |
| **Tools** | Discover, validate, search, apply quick fixes, perform surgical edits (`GherkinDocument`), and run specifications |
| **Prompts** | Guided workflows, such as turning an idea into a specification, implementing missing steps, or investigating failures |

With these, an agent can work alongside an engineer: reading specs, proposing or applying surgical edits with `TextEdit` diff safety, validating against the exact same `GherkinVocabulary` and `GherkinLanguage` rules as the user's editor, and running the selected scenarios.

---

## Extending the platform

*Principle 5: a small core with open edges.*

Core contracts define clean extension boundaries; extensions implement them without coupling Core to specific libraries (no concrete JSON/XML/SQL validators or reflection dependencies in Core) and without depending on sibling extensions:

| Concern | Contract / Extension Edge |
|---|---|
| **Sources** | Where specifications, configuration, and vocabularies are read from |
| **Content** | `DocStringLanguage` SPI for JVM validation/formatting; host editor language injection (`DocStringInjection` ranges) |
| **Languages** | Additional spoken-language dialects, supplied as `GherkinDialects` data in the `GherkinVocabulary` |
| **Expressions** | `ExpressionEngine` (`pickleflow-expression-api`) for custom `#{...}` evaluators; delimiters as `ValueSyntax` data in the `GherkinVocabulary` |
| **Wiring & Glue** | Step discovery / DI integrations producing `StepType` / `ParameterTypeSchema` schemas and binding `@Meta` tags |
| **Engines & Reporting** | Test runners and observers consuming `Feature`, `TagBinder`, and execution events |
