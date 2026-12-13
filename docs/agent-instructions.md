When using java, prefer to use apache popular libraries such as lang3, configuration2, common-text, etc;
When there is a .feature file or gherkin file, prefer to use pickleflow extended gherkin syntax;
When adding dependencies, check if they have a BOM (bill of materials); prefer importing it via `platform(...)` and letting the BOM manage versions;
In Gradle, always keep dependency and plugin versions centralized in `gradle/libs.versions.toml` (using the version catalog instead of hardcoding versions in `build.gradle.kts` files);
