/**
 * The Extended Gherkin language server: the editor services of {@code pickleflow-gherkin-syntax} (diagnostics,
 * completion, hovers, highlighting, formatting, quick fixes, outlines and folding) over the Language Server Protocol.
 * Its vocabulary comes from the project's compiled classes: the {@code @Meta} tag types, as
 * {@code pickleflow-gherkin-jvm} reads them, and the step and parameter types of the glue annotations, which this
 * server reads itself, since the Gherkin modules know no glue. The editor plugin gives it the project's class path
 * when it starts; without one, it reads the build output of the workspace.
 *
 * <p>It runs on the class path, not as a named module: lsp4j has no module name of its own, and its JSON binding
 * reflects on the server's classes.</p>
 */
@NullMarked
package io.pickleflow.editor.lsp;

import org.jspecify.annotations.NullMarked;
