# PickleFlow Runtime & Semantics Test Suite (`pickleflow-runtime-test`)

`pickleflow-runtime-test` is the dedicated verification test module for PickleFlow's core engine semantics, execution scopes, hook lifecycles, runner edge cases, linguistic manners, and universal step annotations.

---

## What Is Covered

- **`TestSuiteSemanticsTest`**: `ExecutionScope` verification (`forScenario`, `forRule`, `forFeature`, `forScenarioOutline`, dynamic node hierarchy).
- **`BackgroundAndHookFeedbackTest`**: Feature Background + Rule Background execution ordering, `@Before`/`@After`/`@BeforeStep`/`@AfterStep` lifecycle hooks, hook failure handling, and suppressed exceptions.
- **`RunnerEdgeCasesTest`**: Parameter type conversion (`{int}`, `{string}`, `{enum}`, etc.), regex step matching, DocString/DataTable injection, and `ScenarioContext` state sharing.
- **`MultiScopeLifecycleIntegrationTest`**: Scoped state sharing and object factory isolation across rules and features.
- **`GherkinLinguisticMannersTest`**: Gherkin dialect synonyms (`Scenario Template`), bullet steps (`*`), `And`/`But` flow, and UTF-8 data.
- **`ParserRoundTripAndI18nTest`**: Lexer/parser accuracy, round-trip idempotency, JSON DocString formatting, and dialect providers.
- **`LocalizedAndCustomStepAnnotationTest`**: Universal `@Step` architecture, custom meta-annotations, and Portuguese `@Dado`/`@Quando`/`@Entao`.
- **`TagFilteringTest`**: Tag expressions, query DSL (`PickleFlowQuery`, `FeatureQuery`, `ScenarioQuery`, `TagQuery`), and attribute ranges.
