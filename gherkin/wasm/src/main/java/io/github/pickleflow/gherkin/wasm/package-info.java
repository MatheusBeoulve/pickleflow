/**
 * The Gherkin modules compiled to WebAssembly: the entry points {@code pickleflow-gherkin.mjs} loads
 * ({@link io.github.pickleflow.gherkin.wasm.PickleFlowWasm}), the language services of a vocabulary
 * ({@link io.github.pickleflow.gherkin.wasm.GherkinSession}) and the document edits its {@code GherkinDocument} handles make
 * ({@link io.github.pickleflow.gherkin.wasm.WasmDocument}). JavaScript reaches them through that module and its typings,
 * {@code pickleflow-gherkin.d.ts}, which document the API; values cross as plain JavaScript objects.
 */
@org.jspecify.annotations.NullMarked
package io.github.pickleflow.gherkin.wasm;
