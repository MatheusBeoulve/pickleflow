# PickleFlow Extensions (`pickleflow-extensions`)

Optional, pluggable implementations of the core PickleFlow APIs and SPIs.

## Intent Catalog

- **Dependency Injection (`pickleflow-injection-api` / `ObjectFactory`):**
  - `pickleflow-picocontainer`: PicoContainer-backed scoped `ObjectFactory`.
  - `pickleflow-spring`: Spring IoC `ObjectFactory`, `ConfigurationSource`, and `Converter` bridges.
- **Expression Evaluation (`pickleflow-expression-api` / `ExpressionEngine`):**
  - `pickleflow-spring-spel`: Spring Expression Language (SpEL) evaluator for `#{...}`.
- **Data Formats & DocStrings (`pickleflow-gherkin-api` / `DocStringLanguage`, `pickleflow-processor-api` / `Converter`):**
  - `pickleflow-jackson`: JSON `DocStringLanguage` + Jackson `Converter`s (`DataTable`, `DocString`, parameters).
  - `pickleflow-sql`: SQL `DocStringLanguage` validation and formatting.
  - `pickleflow-xml`: XML `DocStringLanguage` + XML `Converter`s.
- **Reporters (`pickleflow-processor-api` / `EventRegistrar`, `pickleflow-platform-api` / `EventSource`):**
  - `pickleflow-reporter-console`: Formatted terminal console reporter.
  - `pickleflow-reporter-json`: Native JSON execution reporter.
  - `pickleflow-reporter-junit`: CI-compatible `TEST-*.xml` JUnit XML reporter.
- **Framework Compatibility (`pickleflow-processor-api` / `WorkflowProvider`):**
  - `pickleflow-compat-cucumber`: Run existing Cucumber-JVM step/hook annotations on PickleFlow.
  - `pickleflow-compat-jbehave`: Run existing JBehave step/lifecycle annotations on PickleFlow.
