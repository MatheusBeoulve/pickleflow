/**
 * The Extended Gherkin language server: the editor services of {@code pickleflow-gherkin-syntax} (diagnostics,
 * completion, hovers, highlighting, formatting, quick fixes, outlines, folding, and Go to Definition) over the
 * Language Server Protocol.
 *
 * <p>The server core has no dependency on any runtime, bytecode scanner, or test framework: vocabularies and declaration
 * locations come from {@link io.pickleflow.editor.lsp.api.GlueProvider} implementations discovered via
 * {@link java.util.ServiceLoader} (or passed directly) plus a built-in {@code vocabulary.json} provider.</p>
 *
 * <p>It runs on the class path, not as a named module: lsp4j has no module name of its own, and its JSON binding
 * reflects on the server's classes.</p>
 */
@NullMarked
package io.pickleflow.editor.lsp;

import org.jspecify.annotations.NullMarked;
