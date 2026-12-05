package io.pickleflow.editor.intellij;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves project classpath and sourcepath entries so the language server can scan compiled JVM glue and link back to
 * Java sources when the IntelliJ Java plugin is present.
 */
public interface PickleFlowClasspathResolver {

    /**
     * Resolves {@code jvm.classpath} entries separated by the platform path separator, or {@code null} when unavailable.
     */
    @Nullable String resolveClasspath(@NotNull Project project);

    /**
     * Resolves {@code jvm.sourcepath} entries separated by the platform path separator, or {@code null} when unavailable.
     */
    @Nullable String resolveSourcepath(@NotNull Project project);
}
