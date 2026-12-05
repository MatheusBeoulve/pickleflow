package io.pickleflow.editor.intellij;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Fallback {@link PickleFlowClasspathResolver} used in IDEs without the Java plugin installed.
 */
public final class NoOpClasspathResolver implements PickleFlowClasspathResolver {

    @Override
    public @Nullable String resolveClasspath(@NotNull Project project) {
        return null;
    }

    @Override
    public @Nullable String resolveSourcepath(@NotNull Project project) {
        return null;
    }
}
