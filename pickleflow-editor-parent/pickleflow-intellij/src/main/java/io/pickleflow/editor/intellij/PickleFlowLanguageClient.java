package io.pickleflow.editor.intellij;

import com.intellij.openapi.project.Project;
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * LSP4IJ {@link LanguageClientImpl} bridging IntelliJ project settings and classpath updates to the PickleFlow
 * Language Server.
 */
public final class PickleFlowLanguageClient extends LanguageClientImpl {

    public PickleFlowLanguageClient(@NotNull Project project) {
        super(project);
    }

    @Override
    protected Object createSettings() {
        return buildConfigurationPayload(getProject());
    }

    static @NotNull Map<String, Object> buildConfigurationPayload(@NotNull Project project) {
        PickleFlowSettings settings = PickleFlowSettings.getInstance(project);
        PickleFlowClasspathResolver resolver = project.getService(PickleFlowClasspathResolver.class);
        String classpath = resolver != null ? resolver.resolveClasspath(project) : null;
        String sourcepath = resolver != null ? resolver.resolveSourcepath(project) : null;
        return Map.of("pickleflow", settings.toLspOptions(classpath, sourcepath));
    }
}
