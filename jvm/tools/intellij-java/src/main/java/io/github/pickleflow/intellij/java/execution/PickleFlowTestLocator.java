package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.Location;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.openapi.project.Project;
import com.intellij.psi.search.GlobalSearchScope;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Resolves {@code pickleflow://<resourcePath>[:<line>]} hints emitted by the TeamCity reporter of
 * {@code pickleflow-reporting} back to editable source-root {@code .feature} files.
 */
public final class PickleFlowTestLocator implements SMTestLocator {

    /** Shared stateless locator instance. */
    public static final PickleFlowTestLocator INSTANCE = new PickleFlowTestLocator();

    private PickleFlowTestLocator() {}

    @Override
    @SuppressWarnings("rawtypes")
    public List<Location> getLocation(String protocol,
                                               String path,
                                               Project project,
                                               GlobalSearchScope scope) {
        return getLocation(protocol, path, null, project, scope);
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public List<Location> getLocation(String protocol,
                                               String path,
                                               @Nullable String metaInfo,
                                               Project project,
                                               GlobalSearchScope scope) {
        if (!PickleFlowRunSupport.LOCATION_PROTOCOL.equals(protocol)) {
            return List.of();
        }
        return (List) PickleFlowRunSupport.resolveSourceLocation(project, path);
    }
}
