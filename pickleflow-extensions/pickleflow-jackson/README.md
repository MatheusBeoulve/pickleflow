# PickleFlow Jackson Suite (`pickleflow-jackson`)

## Intent

Provide Jackson-backed JSON support across PickleFlow:

- `DocStringLanguage` (`pickleflow-gherkin-api`) for syntax validation and pretty formatting of `"""json` DocStrings.
- Typed `ParameterConverter`, `DataTableConverter`, and `DocStringConverter` (`pickleflow-processor-api`) mapping JSON payloads and tables via Jackson `ObjectMapper`.
