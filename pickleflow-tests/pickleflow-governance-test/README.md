# PickleFlow Governance & DI Test Suite (`pickleflow-governance-test`)

`pickleflow-governance-test` verifies PickleFlow's `@Meta` tag governance, schema validation, compile-time metadata validation, typed attribute binding, and scenario dependency injection lifecycles.

---

## What Is Covered

- **Scenario DI Isolation & Lifecycle**: `DefaultObjectFactory` scenario-scoped isolation, state sharing across steps via constructor injection, circular dependency detection, and `ObjectFactory` SPI lifecycle (`startScenario`/`stopScenario`).
- **`@Meta` Tag Governance & Schema Validation**: `MetaTagValidator` validation against `TagMode.FREE` and `TagMode.META_ONLY`, enforcement of `@Deprecated` tags, detection of unknown tag attributes and type mismatches.
- **Typed `@Meta` Binding & Parameter Injection**: `MetaTagBinder` typed binding and direct `@Meta` parameter injection into step definitions and lifecycle hooks.
