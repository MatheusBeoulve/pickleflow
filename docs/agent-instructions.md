# Agent Instructions

- Every module is declared in `settings.gradle.kts` with its path and layer; its name comes from the path (`pickleflow-` and the folders joined with `-`, leaving out `jvm/`, `tools/`, `integration-tests/` and a last `core`), and the published-module lists (BOM, publishing, coverage) come from those declarations.
- Keep external dependencies minimal:
  - Contract modules (the `CONTRACT` layer) may only depend on `org.jspecify:jspecify` externally and must not ship `META-INF/services` registrations or JPMS `provides` directives (enforced by `verifyModuleBoundaries`).
  - Never use third-party internal or implementation APIs (enforced by `verifyNoInternalThirdPartyApis`).
- Modules outside `jvm/` are language-neutral: they know nothing of the language a user's glue is written in, and may not depend, even in tests, on a module under `jvm/` (enforced by `verifyModuleBoundaries`). So the CLI and its MCP server (`tools/cli`) know only Gherkin and the interchange formats: what needs a host language reaches them as interchange data written by a producer ([Interchange formats](interchange-formats.md)), never as host-language code or parsing; CLI tests use hand-written fixtures, not producer output.
- When adding dependencies, check if they provide a BOM (bill of materials); prefer importing it via `platform(...)` and letting the BOM manage versions.
- In Gradle, keep all dependency and plugin versions centralized in `gradle/libs.versions.toml` rather than hardcoding versions in `build.gradle.kts` files.
- All PickleFlow modules share the single Maven groupId `io.github.pickleflow` (configured by convention in `pickleflow.java-conventions`).
- Target Java 21 with JPMS (`module-info.java`; a library over dependencies without module names, such as `jvm/config/smallrye`, sets an `Automatic-Module-Name` instead), JSpecify `@NullMarked` (enforced by NullAway), ErrorProne (`-Werror`), Checkstyle (0 warnings/errors), and Javadoc (`-Xwerror`).
- An exported package holds a module's API. What its public classes need from another package, and the state they share with their collaborators, goes in a package `module-info.java` does not export, such as the module's `internal` package (`io.github.pickleflow.platform.runtime.internal`), which is never exported (enforced by `verifyModuleBoundaries`). A public class holds such state in a private internal object instead of opening its members.
- In `.feature` files, prefer PickleFlow Extended Gherkin syntax (`# extended: true`) unless specifically testing plain standard Gherkin (`# extended: false`).
