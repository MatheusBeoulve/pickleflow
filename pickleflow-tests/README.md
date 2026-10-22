# PickleFlow Integration Test Suites (`pickleflow-tests`)

Parent directory for internal end-to-end integration test suites.

## Submodules

- `pickleflow-runtime-test`: execution scopes, background ordering, middleware/lifecycle semantics.
- `pickleflow-governance-test`: `@Meta` tag schema validation, strict tag modes, DI scope isolation.
- `pickleflow-extensions-test`: SpEL/expression evaluation, converters, DocString extensions, and reporting.
- `pickleflow-starter-test`: end-to-end smoke verification of `pickleflow-starter`.
- `pickleflow-spring-starter-test`: end-to-end verification of `pickleflow-spring-starter`.
- `pickleflow-spring-boot-test`: full Spring Boot (`@SpringBootTest`, mocks, scoped beans) integration.
- `pickleflow-tooling-test`: developer tooling and LSP/IDE integration checks.
