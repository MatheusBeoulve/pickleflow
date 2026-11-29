# PickleFlow

PickleFlow is a modular Extended Gherkin toolkit and execution contract platform for Java 21+. It treats `.feature` files
as structured, queryable, and surgically editable source code—providing lossless syntax analysis, model libraries, JVM
bytecode tag scanning, a WebAssembly GC distribution, and minimal execution/compile-time processor contracts.

---

## Current state: active rebuild

The project is being rebuilt as small, focused modules. **Only the modules enabled in the parent `pom.xml`
`<modules>` exist for design and build purposes**:

`pickleflow-reflect-api`, `pickleflow-reflect`, `pickleflow-injection-api`, `pickleflow-expression-api`,
`pickleflow-config-api`, `pickleflow-gherkin-model`, `pickleflow-platform-api`, `pickleflow-processor-api`,
`pickleflow-gherkin-api`, `pickleflow-gherkin-syntax`, `pickleflow-gherkin`, `pickleflow-platform`,
`pickleflow-processor`, `pickleflow-junit-jupiter`, `pickleflow-gherkin-jvm`, `pickleflow-gherkin-wasm`,
`pickleflow-portability`, `pickleflow-lang` (`pickleflow-en`), `pickleflow-extensions` (`pickleflow-picocontainer`),
`pickleflow-starters` (`pickleflow-starter`), and `pickleflow-tests` (`pickleflow-starter-test`).

Everything still commented out in the POM's "Refactor / Reimplementation Queue" (`pickleflow-bom`, `pickleflow-lsp`,
`pickleflow-intellij-plugin`, plus planned lang/extension/starter/test submodules) is
not built yet and currently holds design-intent `README.md` placeholders (plus `pickleflow-bom/pom.xml`) for future
reimplementation on top of the active APIs.

The Extended Gherkin stack (`pickleflow-gherkin-model`, `pickleflow-gherkin-api`, `pickleflow-gherkin-syntax`,
`pickleflow-gherkin`), the JVM bridge (`pickleflow-gherkin-jvm`), the WebAssembly export (`pickleflow-gherkin-wasm`),
the reflection utilities (`pickleflow-reflect*`), and the core API contracts (`*-api`) are implemented and tested.

---

## Working agreements (from the project owner)

* **Only enabled modules count.** Never design new work around legacy modules or queued placeholders; build against the
  enabled modules listed above and their active contracts.
* **Meaningful separation.** Keep portable syntax, semantic model, JVM classpath/reflection bridges, and platform/APT
  contracts strictly separated so editors, LSPs, CLIs, WebAssembly hosts, and future runtimes share the same core.
* **Gherkin layering: `pickleflow-gherkin-model` → `pickleflow-gherkin-api` → `pickleflow-gherkin-syntax` → `pickleflow-gherkin`.**
  `pickleflow-gherkin` is the standalone library to read, write, query, interpolate, expand, and surgically edit feature
  files. `pickleflow-gherkin-syntax` is for editors and static analysis on valid or broken text without building the
  `Feature` model. `pickleflow-gherkin-model` holds pure data records, schemas, dialects, and vocabulary serialization;
  `pickleflow-gherkin-api` holds the `Gherkin` facade, `DocStringLanguage` SPI, `QueryExpression`, and `Interpolator`.
* **Everything users contribute is a Java type.** Dialects, `@Meta` tag types, and step bindings are defined by users as
  Java types. Never invent a parallel, hand-written schema format. `@Meta` types are found by scanning (ClassGraph in
  `pickleflow-gherkin-jvm`), not registration; `@Meta` lives in `pickleflow-gherkin-model`. Derived data (`TagType` and
  vocabulary JSON) is always generated from those types, never written by hand.
* **Out of the Gherkin modules:** glue execution, step/hook invocation, and runtime DI belong in the platform/processor
  layers (`pickleflow-platform-api`, `pickleflow-processor-api`, and future runtime/APT modules); editors only consume
  `StepType` / `ParameterType` plain data via `GherkinVocabulary`.
* **Problems are data.** Every syntax/analysis problem is a `Diagnostic` carrying a `Problem` enum code, named arguments,
  ranges, and resolved severity; tools word or localize messages as needed.
* **No hand-written JSON parser.** Parsing is where bugs and vulnerabilities live. JSON text is read by maintained
  parsers (Jakarta JSON Processing / Jackson on the JVM, `JSON.parse` in browsers); `Vocabularies` only maps parsed
  plain values (`Map`, `List`, primitives) with strict depth/size/text bounds.
* **Prefer small, focused dependencies** over large frameworks, and zero third-party dependencies (outside `org.jspecify`)
  in the portable core modules.
* **Formatting** lives in `pickleflow-gherkin-syntax` (`GherkinFormatter`, `TextEdit`, `GherkinLanguage.format`) and
  handles valid and broken trees; `GherkinWriter` and `GherkinDocument` reuse it.
* **Portable core**: `pickleflow-config-api`, `pickleflow-expression-api`, `pickleflow-injection-api`,
  `pickleflow-gherkin-model`, `pickleflow-platform-api`, `pickleflow-processor-api`, `pickleflow-gherkin-api`,
  `pickleflow-gherkin-syntax`, and `pickleflow-gherkin` must run in WebAssembly GC through TeaVM. Code reachable from
  their portable entry points must not use reflection, `ServiceLoader`, class loaders, SLF4J, ClassGraph, files,
  threads, weak references, `java.text.Normalizer`, or `java.util.StringJoiner`, and must not call
  `Map.copyOf`/`Set.copyOf` on what may be empty (TeaVM's copies of empty collections fail on lookup; use
  `Map.of()`/`Set.of()` then). `pickleflow-portability` enforces this: `PortableCore` exercises every portable API and
  entry point, compiles with TeaVM to Wasm GC, and runs in Node. Keep `switch` expressions from returning mixed
  `JSObject` subtypes in TeaVM JSO code (TeaVM Wasm GC rejects the resulting `java.lang.Object` LUB slot against
  `externref`).
* **JVM-only code stays isolated**: `Path` / `InputStream` / `DefaultGherkin` conveniences not used by portable entry
  points stay unreachable from `PortableCore`; bytecode scanning and reflection-based `@Meta` binding live in
  `pickleflow-gherkin-jvm` (which depends on `pickleflow-gherkin-api`, `pickleflow-reflect`, and ClassGraph—never on
  `pickleflow-gherkin-syntax` or `pickleflow-gherkin`, so their tests can use it).
* **Tag types are data.** Checks, completion, and hovers read `TagType` records, never `Class`; the rules for tag values
  are `TagValues` (`pickleflow-gherkin-model`), shared by editors, validation, and `TagBinder`. Readers of tag types
  must pass `TagTypeReaderContract`.
* **Isolated nodes, fail-fast steps.** `DefaultSuite.run` isolates each child `TestNode` (a failure is reported on it
  and its siblings still run) while a suite's plain actions (steps) stop at their first failure; `proceed` keeps
  invocation semantics and rethrows the first failure. Integrations observe a run through `NodeEvent`s published to
  the events of the context passed to `run(Context, Predicate<TestNode>)` and filter it with that predicate; they
  never re-implement scheduling (the JUnit engine only maps nodes to descriptors).
* **Tests live with the code they test.** Tests that only touch `pickleflow-gherkin-model` types belong in
  `pickleflow-gherkin-model`, not in downstream modules.
* **Reproducible generated code.** Processor output carries no timestamps (`@Generated` has `value` and `comments`
  only).
* Give a recommendation, not a survey; ask before large redesigns, and explain trade-offs simply when asked.

---

## Modules

* `pickleflow-reflect-api` (`io.pickleflow.reflect.api`): `@AliasFor` contract alone, so annotation/model modules can
  declare attribute aliases without depending on `pickleflow-reflect`. No third-party dependencies.
* `pickleflow-reflect` (`io.pickleflow.reflect`): cached annotation reflection (`Annotations`, `AnnotationAttributes`,
  `Reflections`, `Types`, `TypeRef`, `SynthesizedAnnotations`, `ReflectionException`). Depends only on
  `pickleflow-reflect-api`.
* `pickleflow-config-api` (`io.pickleflow.config.api`): read-only `Configuration` (`get`, `getList`) and URI-addressed
  `ConfigurationSource` (`accepts`, `get`). Portable, zero non-JSpecify dependencies.
* `pickleflow-expression-api` (`io.pickleflow.expression.api`): `ExpressionEngine`, `ExpressionContext` (`variable`,
  `bean`, `restricted`), and `ExpressionException`. Portable, zero non-JSpecify dependencies.
* `pickleflow-injection-api` (`io.pickleflow.injection.api`): minimal scoped `ObjectFactory` (`get`, `register`,
  `openScope`, `close`) and `InjectionException`. Portable, zero non-JSpecify dependencies.
* `pickleflow-platform-api` (`io.pickleflow.platform.api`): minimal composable execution and pub/sub contracts:
  `Invocation`, `TestNode`, `@ExecutableSpecification`, `Specification` (`SpecificationProvider` SPI), `Suite`
  (`around`, `aroundWorker`, `aroundEach`, `add`, `run`), `SuiteFactory` (`serial`, `parallel`, `pool`), `Middleware`,
  `Context` (`name`, `configuration`, `objects`, `expressions`, `events`), `Status` (`PASSED`, `FAILED`, `SKIPPED`,
  `PENDING`), `Event`, `EventPublisher`, and `EventSource`. Portable (outside JVM `ServiceLoader` entry point
  `Specification.builder`), depends only on `config-api`, `expression-api`, and `injection-api`.
* `pickleflow-processor-api` (`io.pickleflow.processor.api`): compile-time APT bridge annotations (`@Group`,
  `@Glue`, `@GlueScanPackage`, `@Where`, `@Step`, `@Middleware`, `@OnEvent`, `@ParameterType`, `@DataTableType`,
  `@DocStringType`), `SpecificationEvent`, `Converter`s (`ParameterConverter`, `DataTableConverter`,
  `DocStringConverter`, `TagConverter`), `GlueProvider`, `GlueDefinition`, `StepCall`, and `ScopeTarget`. Portable,
  depends on `gherkin-model`, `gherkin-api`, and `platform-api`.
* `pickleflow-platform` (`io.pickleflow.platform`): default execution runtime (`DefaultSpecificationBuilder`,
  `DefaultSpecificationProvider`, indexed `GherkinSuiteAssembler` with O(1) literal dispatch, kind-partitioned
  `StepMatcher`s and a bounded match cache, `DefaultSuite` (`statusOf`), `NodeEvent`, `DefaultSuiteFactory`,
  `DefaultEventBus`, `PropertiesConfiguration`, recursive file/folder `FeatureLoader`, `ObjectFactories`,
  `PickleFlowRunner`). Depends only on `processor-api`, `gherkin`, and `org.opentest4j` (failed assumptions map to
  `SKIPPED` by type, never by class-name strings).
* `pickleflow-processor` (`io.pickleflow.processor`): Java 21 JPMS compile-time annotation processor
  (`PickleFlowProcessor`, `ModelExtractor`, `ExpressionCompiler`, `WhereCompiler`, `GlueGenerator`,
  `TagConverterGenerator`), generating thin zero-reflection per-class glue wiring (`$<Owner>_Glue$`,
  `$<Meta>_TagConverter$`) and `META-INF/services` registrations via Palantir JavaPoet. Depends on `processor-api`,
  `gherkin`, and `com.palantir.javapoet`.
* `pickleflow-junit-jupiter` (`io.pickleflow.junit.jupiter`): JUnit Platform `TestEngine` (`PickleFlowTestEngine`)
  discovering `@ExecutableSpecification` factory methods returning `Stream<TestNode>`, mapping `DefaultSuite` trees to
  descriptors, and reporting `DefaultSuite.run` through its `NodeEvent`s. Depends on `platform` and
  `junit-platform-engine`.
* `pickleflow-lang` / `pickleflow-en` (`io.pickleflow.lang.en`): English `@Given`, `@When`, `@Then`, `@And`, `@But`
  annotations over `@Step`.
* `pickleflow-extensions` / `pickleflow-picocontainer` (`io.pickleflow.picocontainer`): PicoContainer-backed scoped
  `ObjectFactory` registered via `ServiceLoader`.
* `pickleflow-starters` / `pickleflow-starter`: zero-code dependency bundle exposing only `platform-api`,
  `processor-api`, and `en` at compile scope while keeping `platform`, `junit-jupiter`, and `picocontainer` at
  `runtime` scope (`pickleflow-processor` is configured in `annotationProcessorPaths` / `testAnnotationProcessor`).
* `pickleflow-tests` / `pickleflow-starter-test`: end-to-end verification suite running specs against
  `pickleflow-starter` via both JUnit Platform `PickleFlowTestEngine` and `PickleFlowRunner`.
* `pickleflow-gherkin-model` (`io.pickleflow.gherkin.model` and subpackages): pure Extended Gherkin data model and
  schemas with zero framework dependencies:
  * Root: `Feature`, `Background`, `Rule`, `Scenario`, `Examples`, `ExampleRow`, `StepNode`, `StepKeyword`, `DataTable`,
    `DocString`, `Tag`, `Comment`, `Located`, `Location`, `Word`, `ValueSyntax`, `ValueSpan`, `GherkinException`.
  * `dialect`: `GherkinDialect` (`ENGLISH`, `SPANISH`, `PORTUGUESE`) and `GherkinDialects`.
  * `docstring`: `DocStringProblem`, `DocStringViolation`.
  * `step`: `StepType` (`Kind`, `PatternKind`, `Parameter`, `Argument`), `ParameterType`.
  * `tag`: `@Meta`, `MetaTarget`, `MetaTagException`, `MetaTagViolation`, `EffectiveTags`, `TagType`, `TagAttribute`,
    `AttributeType`, `TagValues`.
  * `vocabulary`: `GherkinVocabulary`, `Vocabularies` (bounded plain-data codec, `FORMAT = 1`), `VocabularyProblem`.
* `pickleflow-gherkin-api` (`io.pickleflow.gherkin.api`; depends on `gherkin-model` and `expression-api`):
  `Gherkin` facade, `GherkinSyntaxException`, `DocStringLanguage`, `DocStringLanguages`, `QueryExpression` (and
  combinators), `QueryTarget`, `QuerySyntaxException`, and `Interpolator`. Test jar publishes `TagTypeReaderContract`.
* `pickleflow-gherkin-syntax` (`io.pickleflow.gherkin.syntax` and `.tag`; depends on `pickleflow-gherkin-api` alone):
  lossless, error-tolerant Extended Gherkin for editors and static analysis:
  * `GherkinLexer` (restartable `int`-state lexer), `GherkinSyntaxParser` (`SyntaxTree` and `TreeSink` streaming),
    `GherkinGrammar`, `TagGrammar`, `TokenCursor`, `TreeBuilder`.
  * `Diagnostic`, `Problem` (`SYNTAX`, `META_TAG`, `DOCSTRING`, `OUTLINE`, `STEP`, `LINT`), `Lints`, `MetaTagValidator`.
  * `GherkinLanguage` (cached per-tree analyses: `diagnostics`, `docStrings`, `values`, `parameters`, `highlights`,
    `complete`, `hover`, `quickFixes`, `stepMatcher`), `StepMatcher`, `GherkinFormatter`, `TextEdit`, `DocumentOutline`,
    `ScenarioOutlines`, `Indentation`, `TagContext`, `TableCells`, `Literals`, `Directives`.
* `pickleflow-gherkin` (`io.pickleflow.gherkin` and subpackages; depends on `pickleflow-gherkin-api` and
  `pickleflow-gherkin-syntax`): standalone Gherkin library:
  * `DefaultGherkin`, `GherkinParser` (`GherkinAssembler`), `GherkinWriter`, `GherkinDocument` (surgical text-preserving
    edits returning cumulative `List<TextEdit>`), `Outlines`, `DocStrings`, `TagSyntax`, `DefaultInterpolator`, and
    `query` (`Queries`, `QueryLanguageParser`, `QueryText`, `ModelQueryTarget`, fluent `FeatureQuery`/`ScenarioQuery`/`TagQuery`).
* `pickleflow-gherkin-jvm` (`io.pickleflow.gherkin.jvm`; depends on `pickleflow-gherkin-api`, `pickleflow-reflect`, and
  ClassGraph): `TagTypes`, `ClassFileTagTypes`, `ClasspathFingerprint`, `ClasspathVocabulary` (`scan`, `scanIfChanged`,
  `cached`), `TagBinder`, and `MetaQueries`.
* `pickleflow-gherkin-wasm` (`io.pickleflow.gherkin.wasm`; depends on `pickleflow-gherkin`): compiles `PickleFlowWasm`,
  `GherkinSession`, and `WasmDocument` with TeaVM (`ADVANCED`, minified) to `target/wasm/pickleflow-gherkin.wasm` with
  `pickleflow-gherkin.mjs`, `pickleflow-gherkin.d.ts`, `package.json`, and `sample.html`; verified in Node (`node --test`).
* `pickleflow-portability` (never installed or deployed): TeaVM Wasm GC + Node runtime verification (`PortableCore`) of
  all portable APIs and Gherkin modules.

Extended Gherkin is specified in **`docs/extended-gherkin.md`**. `ExtendedGherkinDocTest` (`pickleflow-gherkin`) and
`ExtendedGherkinSyntaxDocTest` (`pickleflow-gherkin-syntax`) verify the spec against the implementation: keep all three
in step.

---

## Development constraints

* **Error Prone, NullAway, and JSpecify**: the parent POM compiles every module with Error Prone and NullAway
  (`OnlyNullMarked`, `JSpecifyMode`); every enabled module marks all main packages `@NullMarked` (`package-info.java`).
  Error Prone errors fail the build; fix warnings in code you touch (`MissingSummary` is ignored per parent POM). Test
  compilation runs Error Prone without NullAway.
* **Null checks**: an abstract method or record component that allows `null` is annotated `@Nullable`. Public APIs
  validate non-null arguments with `Objects.requireNonNull(x, "x")`. Internal invariants fail with
  `IllegalStateException` explaining why.
* **JPMS**: every enabled module except the TeaVM Wasm modules (`pickleflow-portability`, `pickleflow-gherkin-wasm`)
  is a named JPMS module (`io.pickleflow.*`) requiring `transitive org.jspecify`. Every new main package needs a
  `@NullMarked` `package-info.java` and an `exports` entry.
* **Annotation reflection** goes through `pickleflow-reflect` (`Annotations`, `AnnotationAttributes`), never raw
  `isAnnotationPresent` or uncached reflection; no `spring-core`.
* **API modules stay implementation-free**: core contracts do not depend on concrete runtime frameworks, loggers, or
  extensions.

---

## Common commands

* Full build and tests, offline (every enabled module): `./mvnw -o clean test`. Runs `pickleflow-portability` and
  `pickleflow-gherkin-wasm` in Node (`node` on `PATH`); `-Dportability.run.skip=true` and `-Dwasm.test.skip=true`
  compile the Wasm bundles without running Node.
* One module with upstream dependencies: `./mvnw -o -q test -pl pickleflow-gherkin-syntax -am`.
* One test: `./mvnw -o test -pl pickleflow-gherkin-syntax -am -Dtest=RobustnessTest -Dsurefire.failIfNoSpecifiedTests=false`.

The version is `${revision}${changelist}` (`dev` locally; `projectVersion` is `0.1.0`, resolved by
`flatten-maven-plugin` into `.flattened-pom.xml`, ignored by git). The build is offline: any dependency must already
be in the local Maven repository.
