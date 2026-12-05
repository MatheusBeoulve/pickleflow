package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.WorkspaceContext;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * {@link GlueProvider} reading PickleFlow {@code @Meta} tag annotations and {@code pickleflow-glue-annotation-api}
 * step, parameter, and DocString definitions from compiled JVM class files in the workspace.
 *
 * @since 0.1.0
 */
public final class JvmGlueProvider implements GlueProvider {

    /** Creates the JVM glue provider for {@link java.util.ServiceLoader}. */
    public JvmGlueProvider() {}

    @Override
    public String id() {
        return "pickleflow-jvm";
    }

    @Override
    public int priority() {
        return 100;
    }

    @Override
    public Set<String> watchPatterns() {
        return Set.of("**/*.class");
    }

    @Override
    public boolean supports(WorkspaceContext context) {
        Objects.requireNonNull(context, "context");
        return !JvmWorkspaceRoots.classRoots(context).isEmpty();
    }

    @Override
    public GlueSnapshot load(WorkspaceContext context) {
        Objects.requireNonNull(context, "context");
        List<Path> classRoots = JvmWorkspaceRoots.classRoots(context);
        if (classRoots.isEmpty()) {
            return GlueSnapshot.EMPTY;
        }
        List<Path> sourceRoots = JvmWorkspaceRoots.sourceRoots(context);
        return ClassFileGlueScanner.scan(classRoots, sourceRoots);
    }
}
