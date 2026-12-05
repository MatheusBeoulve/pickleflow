package io.pickleflow.editor.intellij;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Spawns the bundled PickleFlow Language Server JAR over stdio via {@link OSProcessStreamConnectionProvider}.
 */
public final class PickleFlowServerConnectionProvider extends OSProcessStreamConnectionProvider {

    static final String PLUGIN_ID = "io.pickleflow.intellij";
    static final String BUNDLED_SERVER_RELATIVE_PATH = "server/pickleflow-lsp-server.jar";

    private final Project project;

    public PickleFlowServerConnectionProvider(@NotNull Project project) {
        this.project = Objects.requireNonNull(project, "project");
        PickleFlowSettings.State state = PickleFlowSettings.getInstance(project).getState();
        Path serverJar = resolveServerJar(state.serverJarPath, pluginRootPath());
        GeneralCommandLine commandLine = buildCommandLine(
                resolveJavaExecutable(System.getProperty("java.home"),
                        System.getProperty("os.name", "")),
                serverJar,
                project.getBasePath());
        setCommandLine(commandLine);
    }

    @Override
    public @NotNull Map<String, Object> getInitializationOptions(@Nullable VirtualFile rootUri) {
        return buildInitializationOptions();
    }

    private @NotNull Map<String, Object> buildInitializationOptions() {
        PickleFlowSettings settings = PickleFlowSettings.getInstance(project);
        PickleFlowClasspathResolver resolver = project.getService(PickleFlowClasspathResolver.class);
        String classpath = resolver != null ? resolver.resolveClasspath(project) : null;
        String sourcepath = resolver != null ? resolver.resolveSourcepath(project) : null;
        return settings.toLspOptions(classpath, sourcepath);
    }

    static @NotNull GeneralCommandLine buildCommandLine(@NotNull Path javaExecutable,
                                                        @NotNull Path serverJar,
                                                        @Nullable String basePath) {
        GeneralCommandLine cmd = new GeneralCommandLine()
                .withExePath(javaExecutable.toString())
                .withParameters("-jar", serverJar.toString())
                .withCharset(StandardCharsets.UTF_8);
        if (basePath != null && !basePath.isBlank()) {
            cmd.withWorkDirectory(basePath);
        }
        return cmd;
    }

    static @NotNull Path resolveJavaExecutable(@Nullable String javaHome, @NotNull String osName) {
        String exe = osName.toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        if (javaHome != null && !javaHome.isBlank()) {
            Path candidate = Path.of(javaHome, "bin", exe);
            if (Files.isExecutable(candidate)) {
                return candidate;
            }
        }
        return Path.of(exe);
    }

    static @NotNull Path resolveServerJar(@Nullable String customPath, @Nullable Path pluginRoot) {
        if (customPath != null && !customPath.isBlank()) {
            return Path.of(customPath.strip()).toAbsolutePath().normalize();
        }
        if (pluginRoot != null) {
            return pluginRoot.resolve(BUNDLED_SERVER_RELATIVE_PATH).toAbsolutePath().normalize();
        }
        return Path.of(BUNDLED_SERVER_RELATIVE_PATH).toAbsolutePath().normalize();
    }

    private static @Nullable Path pluginRootPath() {
        IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID));
        return plugin != null ? plugin.getPluginPath() : null;
    }
}
