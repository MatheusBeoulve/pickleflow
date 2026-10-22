# PickleFlow Tooling Test Suite (`pickleflow-tooling-test`)

`pickleflow-tooling-test` verifies developer tooling integration across the PickleFlow CLI (`pickleflow-cli`) and IDE language service bridge (`pickleflow-ide`).

---

## What Is Covered

- **`ConfigAndCliUseCasesTest`**: CLI commands (`run`, `format`, `tags`, `report`), exit codes, snippet generation for undefined steps, and layered configuration precedence (defaults < file < system properties < programmatic overrides).
- **`IdeBridgeUseCasesTest`**: `PickleFlowLanguageService` and `PickleFlowIdeBridge`: workspace indexing, diagnostics, code completion, hover documentation, go-to-definition, quick fixes (step stub generation, multiline tag toggling), and formatting.
