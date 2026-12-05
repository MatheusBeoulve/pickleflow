package io.pickleflow.editor.lsp.api;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The workspace the language server is serving, passed to {@link GlueProvider}s when loading glue.
 *
 * @param roots   workspace root directories, in the order the editor reported them
 * @param options host or client configuration options (for example classpath overrides or vocabulary file paths)
 * @since 0.1.0
 */
public record WorkspaceContext(List<Path> roots, Map<String, String> options) {

    /** A context with no workspace roots and no options. */
    public static final WorkspaceContext EMPTY = new WorkspaceContext(List.of(), Map.of());

    /**
     * Validates and defensively copies workspace context components.
     *
     * @throws NullPointerException if any component is {@code null}
     */
    public WorkspaceContext {
        roots = List.copyOf(Objects.requireNonNull(roots, "roots"));
        options = Map.copyOf(Objects.requireNonNull(options, "options"));
    }

    /**
     * Creates a workspace context with {@code roots} and no options.
     *
     * @param roots workspace root directories
     * @return the context
     */
    public static WorkspaceContext of(List<Path> roots) {
        return new WorkspaceContext(roots, Map.of());
    }
}
