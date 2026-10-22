# PickleFlow LSP (`pickleflow-lsp`)

Language Server Protocol (LSP 3.17) JSON-RPC server (`stdio` and TCP) for Gherkin and Extended Gherkin.

## Intent

- Wrap `pickleflow-gherkin-syntax` (`GherkinLanguage`), `pickleflow-gherkin`, and `pickleflow-gherkin-jvm` directly (without any intermediate `language-service` layer).
- Own LSP wire protocol DTOs and JSON-RPC transport.
- Manage multi-file workspace indexing: open documents, workspace symbol search, go-to-definition back to `@Step` / `@Meta` Java sources (keyed by canonical `StepType.id` / `TagType.id`), and find-references across `.feature` files.
