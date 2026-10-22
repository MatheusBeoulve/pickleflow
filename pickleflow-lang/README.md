# PickleFlow Language Annotations (`pickleflow-lang`)

Parent module for localized Java authoring annotations (`pickleflow-en`, `pickleflow-pt`, `pickleflow-es`).

## Intent

- Gherkin `.feature` keyword dialects already live portably in `pickleflow-gherkin-model` (`GherkinDialects.builtIn()`).
- These modules exist solely to provide ergonomic, localized Java step and meta-tag annotations built on `pickleflow-processor-api` (`@Step`) and `pickleflow-reflect-api` (`@AliasFor`).
