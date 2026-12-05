package io.pickleflow.editor.lsp.api;

import java.util.Set;

/**
 * Supplies Extended Gherkin vocabulary entries (step definitions, parameter types, tag types, DocString types,
 * dialects, variables) and source declaration locations for a workspace.
 *
 * <p>Implementations are discovered via {@link java.util.ServiceLoader} or passed directly to the language server.
 * Language- or framework-specific providers (such as PickleFlow JVM annotations, third-party step frameworks, or
 * external vocabulary files) implement this interface without coupling the core language server to any runtime or
 * annotation model.</p>
 *
 * @since 0.1.0
 */
public interface GlueProvider {

    /**
     * Unique, stable identifier for this provider (for example {@code "pickleflow-jvm"} or {@code "vocabulary-json"}).
     *
     * @return provider identifier
     */
    String id();

    /**
     * Precedence when merging snapshots from multiple providers in the same workspace: lower values win on colliding
     * definitions.
     *
     * @return provider priority (defaults to {@code 100})
     */
    default int priority() {
        return 100;
    }

    /**
     * Glob patterns of files whose changes should trigger reloading this provider's glue (for example
     * <code>"**&#47;*.class"</code> or <code>"**&#47;vocabulary.json"</code>).
     *
     * @return watch glob patterns, empty by default
     */
    default Set<String> watchPatterns() {
        return Set.of();
    }

    /**
     * Returns whether this provider can supply glue for {@code context}.
     *
     * @param context the workspace context
     * @return {@code true} if {@link #load(WorkspaceContext)} should be invoked for this workspace
     */
    boolean supports(WorkspaceContext context);

    /**
     * Loads the glue vocabulary and declaration locations for {@code context}.
     *
     * @param context the workspace context
     * @return the discovered glue snapshot
     */
    GlueSnapshot load(WorkspaceContext context);
}
