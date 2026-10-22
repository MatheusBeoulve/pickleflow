# PickleFlow BOM (`pickleflow-bom`)

Bill of Materials (BOM) managing aligned dependency versions across all published PickleFlow modules.

## Intent

- Provide a single `<dependencyManagement>` import (`io.pickleflow:pickleflow-bom`) for user projects.
- Currently manages all 13 active published core API and Extended Gherkin modules (plus `javapoet`). Deferred runtime, starter, language, and extension coordinates will be re-added as each module is implemented on top of the redesigned APIs.
