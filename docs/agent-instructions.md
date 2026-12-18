# Agent Instructions

- Keep external dependencies minimal:
  - API modules (`*/api`, `*-api`, `*/model`) may only depend on `org.jspecify:jspecify` externally and must not ship `META-INF/services` registrations or JPMS `provides` directives (enforced by `verifyModuleBoundaries`).
  - Never use third-party internal or implementation APIs (enforced by `verifyNoInternalThirdPartyApis`).
- The CLI and its MCP server are language-neutral: they may depend only on the Gherkin modules (not `gherkin/jvm`) and `interchange` (enforced by `verifyModuleBoundaries`). What needs a host language reaches them as interchange data written by a producer ([Interchange formats](interchange-formats.md)), never as host-language code or parsing; CLI tests use hand-written fixtures, not producer output.
- When adding dependencies, check if they provide a BOM (bill of materials); prefer importing it via `platform(...)` and letting the BOM manage versions.
- In Gradle, keep all dependency and plugin versions centralized in `gradle/libs.versions.toml` rather than hardcoding versions in `build.gradle.kts` files.
- All PickleFlow modules share the single Maven groupId `io.github.matheusbeoulve.pickleflow` (configured by convention in `pickleflow.java-conventions`).
- Target Java 21 with JPMS (`module-info.java`), JSpecify `@NullMarked` (enforced by NullAway), ErrorProne (`-Werror`), Checkstyle (0 warnings/errors), and Javadoc (`-Xwerror`).
- In `.feature` files, prefer PickleFlow Extended Gherkin syntax (`# extended: true`) unless specifically testing plain standard Gherkin (`# extended: false`).
