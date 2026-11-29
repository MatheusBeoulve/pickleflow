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
  `Feature` model. `pickleflow-gherkin-model` holds pure data records, schemas, dialects, vocabulary serialization, and
  the rules over the model that any source of it shares (`TagValues`, the query language); `pickleflow-gherkin-api`
  holds the `Gherkin` facade, `DocStringLanguage` SPI, and `Interpolator`. Queries match the model as given and never
  evaluate values: interpolation (`Interpolator`) happens before, so the model needs no `expression-api`.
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
* **Isolated nodes, fail-fast steps.** `DefaultSuite.run` isolates each child `Node` (a failure is reported on it and
  its siblings still run) while a suite's plain actions (steps) stop at their first failure. Middlewares always run and
  only actions are cut short: later actions still pass through `aroundEach` but are not run, and the failure reaches
  `aroundWorker` and `around`; `proceed` keeps invocation semantics and rethrows the first failure. Integrations observe
  a run through `NodeEvent`s published to the events of the context passed to `run(Context, Predicate<Node>)` and filter
  it with that predicate; they never re-implement scheduling (the JUnit engine only maps nodes to descriptors).
* **One copy of each rule.** Build tools (the processor, future LSP/CLI) call the Gherkin modules' rules
  (`StepMatcher`, `Queries`, `TagValues`, `GherkinLanguage`) and never re-implement them; when a rule is missing, add
  it to the owning module.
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
  `registerFactory` for zero-reflection construction, `openScope`, `close`) and `InjectionException`. Portable, zero
  non-JSpecify dependencies.
* `pickleflow-platform-api` (`io.pickleflow.platform.api`): minimal composable execution and pub/sub contracts:
  `Invocation`, `Node`, `Suite` (`around`, `aroundWorker`, `aroundEach`, `add`,
  `run`), `SuiteFactory` (`serial`, `parallel`, `pool`), `Middleware`, `Context` (`name`, `configuration`, `objects`,
  `expressions`, `events`), `Status` (`PASSED`, `FAILED`, `SKIPPED`, `PENDING`), `PendingException`, `Event`,
  `EventPublisher`, and `EventSource`. Knows nothing of Gherkin: a leaf node is a one-step suite. Portable, depends
  only on `config-api`, `expression-api`, and `injection-api`.
* `pickleflow-processor-api` (`io.pickleflow.processor.api`): compile-time APT bridge annotations (`@Group`, `@Glue`,
  `@GlueScanPackage`, `@Where`, `@Step`, `@Around`, `@OnEvent`, `@ParameterType`, `@DataTableType`, `@DocStringType`),
  `SpecificationEvent`, `UndefinedStepException`, `Specification` (`SpecificationProvider` SPI), `Converter`s
  (`ParameterConverter`, `DataTableConverter`, `DocStringConverter`, `TagConverter`), `GlueProvider` (`definition()`
  data, `wire(scope, suite, target)` applying its `@Around` methods and glue scopes to each tree node,
  `subscribe(events, objects)` subscribing its `@OnEvent` methods), `GlueDefinition` (data only: parameter types,
  `GroupTagBinding`s, `StepBinding`s with `StepInvoker`; `Builder.include` merges), `StepCall`, and `ScopeTarget` (the
  node being wired: `matches(where)`, `inGroup(type)`, `groupTag`, `requireTag`). Portable (outside JVM `ServiceLoader`
  entry point `Specification.builder`), depends on `gherkin-model`, `gherkin-api`, and `platform-api`.
* `pickleflow-platform` (`io.pickleflow.platform`): default execution runtime (`DefaultSpecificationBuilder`,
  `DefaultSpecificationProvider`, indexed `GherkinSuiteAssembler` with O(1) literal dispatch, kind-partitioned
  `StepMatcher`s and a bounded match cache, `DefaultSuite` (`statusOf`), `NodeEvent`, `DefaultSuiteFactory`,
  `DefaultEventBus`, `PropertiesConfiguration` and layered `CompositeConfiguration`, recursive file/folder
  `FeatureLoader`, `ObjectFactories`, `PickleFlowRunner` (`subscribeListeners` lets every provider subscribe). The
  runtime builds the tree (features, rules, group buckets, scenarios, steps, `SpecificationEvent`s, step matching) and
  calls each provider's `wire` per node; it never interprets `@Around` or `@OnEvent`. Depends only on `processor-api`,
  `gherkin`, and `org.opentest4j` (failed assumptions map to `SKIPPED` by type, never by class-name strings).
* `pickleflow-processor` (`io.pickleflow.processor`): Java 21 JPMS compile-time annotation processor
  (`PickleFlowProcessor`, `ModelExtractor`, `TagTypeElements`, `GlueGenerator`, `TagConverterGenerator`,
  `FeatureChecks`), generating per-class glue that orchestrates itself through `platform-api` (`$<Owner>_Glue$`: a
  static `DEFINITION`, `wire` mapping each `@Around` to `around`/`aroundWorker`/`aroundEach` and registering the glue
  class in each scenario scope, `subscribe`, a `create(ObjectFactory)` per glue class, and private `instance` lookups)
  and tag converters
  (`$<Meta>_TagConverter$` embedding its `TagType` as `TYPE` and binding through `TagValues`) plus
  `META-INF/services` registrations via Palantir JavaPoet. It reuses the Gherkin rules instead of copying them: step
  patterns through `StepMatcher.captures`, `@Where` through `Queries.parse` (emitted as `WHERE_n = Queries.parse(...)`
  constants), and tag
  types through `TagTypeElements` (passes `TagTypeReaderContract`). With `-Apickleflow.features=<dirs>`,
  `FeatureChecks` runs `GherkinLanguage.diagnostics` over those `.feature` files against the compilation's glue and
  reports each problem as a warning (pass it to the `default-testCompile` execution, whose `compilerArgs` the parent
  POM overrides). Depends on `processor-api`, `gherkin`, `reflect-api`, and `com.palantir.javapoet`.
* `pickleflow-junit-jupiter` (`io.pickleflow.junit.jupiter`): JUnit Platform `TestEngine` (`PickleFlowTestEngine`)
  discovering methods annotated with its own `@ExecutableSpecification` (no-arg factories returning `Stream<Node>`),
  mapping `DefaultSuite` trees to descriptors, and reporting `DefaultSuite.run` through its `NodeEvent`s; glue listeners
  come from `PickleFlowRunner.subscribeListeners`. Depends on `platform` and `junit-platform-engine` (never on glue
  types).
* `pickleflow-lang` / `pickleflow-en` (`io.pickleflow.lang.en`): English `@Given`, `@When`, `@Then`, `@And`, `@But`
  annotations over `@Step`.
* `pickleflow-extensions` / `pickleflow-picocontainer` (`io.pickleflow.picocontainer`): PicoContainer-backed scoped
  `ObjectFactory` registered via `ServiceLoader`.
* `pickleflow-starters` / `pickleflow-starter`: zero-code dependency bundle exposing only `platform-api`,
  `processor-api`, `en`, and `junit-jupiter` (for `@ExecutableSpecification`) at compile scope while keeping
  `platform` and `picocontainer` at `runtime` scope (`pickleflow-processor` is configured in
  `annotationProcessorPaths` / `testAnnotationProcessor`).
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
  * `query`: `QueryExpression` (`matches` alone), `QueryExpressions` (`and`, `or`, `not`), `QueryTarget`,
    `ModelQueryTarget`, `QuerySyntaxException`, the Query Language (`Queries`, `QueryLanguageParser`, `QueryText`, tag,
    name, kind and file expressions), and fluent `FeatureQuery`/`ScenarioQuery`/`TagQuery`.
* `pickleflow-gherkin-api` (`io.pickleflow.gherkin.api`; depends on `gherkin-model` and `expression-api`):
  `Gherkin` facade, `GherkinSyntaxException`, `DocStringLanguage`, `DocStringLanguages`, and `Interpolator`. Test jar
  publishes `TagTypeReaderContract`.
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
    edits returning cumulative `List<TextEdit>`), `Outlines`, `DocStrings`, `TagSyntax`, and
    `DefaultInterpolator` (`Gherkin.query` and `scenarios` delegate to `gherkin-model`'s `Queries`).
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
  extensions, and API interfaces declare abstract methods only (no `static` or `default` methods); behavior lives in
  the implementing module.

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
