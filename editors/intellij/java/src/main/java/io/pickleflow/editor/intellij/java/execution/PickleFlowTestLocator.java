package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Location;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.openapi.project.Project;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Resolves {@code pickleflow://<resourcePath>[:<line>]} hints emitted by {@code pickleflow-reporting-teamcity} back to
 * editable source-root {@code .feature} files.
 */
public final class PickleFlowTestLocator implements SMTestLocator {

    /** Shared stateless locator instance. */
    public static final PickleFlowTestLocator INSTANCE = new PickleFlowTestLocator();

    private PickleFlowTestLocator() {}

    @Override
    @SuppressWarnings("rawtypes")
    public @NotNull List<Location> getLocation(@NotNull String protocol,
                                               @NotNull String path,
                                               @NotNull Project project,
                                               @NotNull GlobalSearchScope scope) {
        return getLocation(protocol, path, null, project, scope);
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public @NotNull List<Location> getLocation(@NotNull String protocol,
                                               @NotNull String path,
                                               @Nullable String metaInfo,
                                               @NotNull Project project,
                                               @NotNull GlobalSearchScope scope) {
        if (!PickleFlowRunSupport.LOCATION_PROTOCOL.equals(protocol)) {
            return List.of();
        }
        return (List) PickleFlowRunSupport.resolveSourceLocation(project, path);
    }
}
