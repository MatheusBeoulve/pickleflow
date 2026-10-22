# PickleFlow Starter Verification Suite (`pickleflow-starter-test`)

`pickleflow-starter-test` is the pure end-to-end smoke and integration test module for the standard batteries-included `pickleflow-starter`.

It verifies that an application consuming only `pickleflow-starter` gets full native JUnit 5 Platform engine discovery, runner execution, tag filtering, and report generation without requiring any optional plugins or tooling on the classpath.

---

## What Is Covered

- **`FeatureSuiteTest`**:
  - JUnit 5 Platform native engine execution (`PickleFlowTestEngine`) discovered via `junit-platform.properties`.
  - Dynamic test generation via `@TestFactory` and `PickleFlowJUnit`.
  - Direct execution via `PickleFlowRunner`.
  - Basic tag query filtering and property overrides.
- **`TagFilteringTest`**:
  - Tag prefix semantics (`@Smoke` vs `Smoke`).
  - Feature-level tag inheritance (`@Banking`).
  - Example-level tag selection (`@Valid`, `@Boundary`).
  - Boolean AND filtering and context predicates.

---

## Running the Verification Suite

From the repository root:

```bash
./mvnw test -pl pickleflow-tests/pickleflow-starter-test
```
