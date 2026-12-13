# pickleflow-it-fixture-sources

Feature files and Java glue that the integration tests use as **input**. Nothing here is code this build compiles.
That's why the module has only `src/main/resources`, even for its `.java` files.

## Who reads it

| Suite | What it does with the fixtures |
|---|---|
| `pickleflow-execution-it` (`SharedFixturesAlignmentTest`, `VisibilityAlignmentTest`) | Compiles the glue and features itself, running javac with the PickleFlow processor in a temporary directory, checks what the processor reports, and runs the result in its own class loader. |
| `pickleflow-intellij-java` (`PickleFlowFixturesIntegrationTest`, `VisibilityAlignmentIntegrationTest`) | Opens them in a headless IDE as a user's sources, and checks highlighting, problems, navigation and fixes. It adds this module's `src/main/resources` as a resource folder; it does not depend on the module. |

Both suites check the same fixtures, so the processor, the runtime and the editor must agree on them.

## Why the `.java` files are not sources

- **The tests compile them, and need to.** The processor must run while the tests watch, so they can check what it
  reports. Classes compiled by the build would also sit on the test class path, where the runtime could discover them
  alongside the ones a test compiles.
- **Some are meant to be wrong.** The `failing/` and `warnings/` features, the deprecated annotations and
  `visibility/broken` exist to make the tools complain. `visibility/broken` holds glue that cannot compile.
- **The editor tests want text, not classes.** They load each file as if a user had typed it.

Because they are not under a source root, the IDE does not highlight or navigate these `.java` files. That is
expected.

## Layout

```
fixtures/
  features/passing/    features that compile and run cleanly
  features/warnings/   features that compile with exactly the warnings their test expects
  features/failing/    features that fail, with exactly the errors their test expects
  glue/demo/           the glue for the features above
  glue/payments/, glue/refunds/   package-scoped glue for passing/payments/ and passing/refunds/
  glue/sharedlib/      library glue compiled as its own module (execution suite only)
  visibility/          @Glue visibility cases; expectations.txt is the contract both suites check
```

## Adding a fixture

Both suites fail when a file here is never read. A new fixture needs its assertions in each suite that should check
it. A file left to one suite on purpose must be added to that other suite's exclusions, as `glue/sharedlib/` is in
`PickleFlowFixturesIntegrationTest`.
