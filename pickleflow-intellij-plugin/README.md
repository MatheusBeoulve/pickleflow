# PickleFlow IntelliJ Plugin (`pickleflow-intellij-plugin`)

IntelliJ IDEA plugin for Extended Gherkin editing, navigation, intentions, and test execution.

## Intent

- Integrate directly with `pickleflow-gherkin-syntax` + `pickleflow-gherkin` + `pickleflow-gherkin-jvm` (or `pickleflow-lsp`), without legacy `pickleflow-language-service` or `pickleflow-ide` adapter layers.
- Provide PSI/editor highlighting, diagnostics & quick fixes (`QuickFixes` + `TextEdit`s), completions, hover documentation, formatting (`GherkinFormatter`), DocString language injection, Java/Gherkin step & tag navigation, and test run configurations.
