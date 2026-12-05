package io.pickleflow.editor.intellij;

import com.intellij.execution.configurations.GeneralCommandLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowServerConnectionProviderTest {

    @Test
    void resolvesServerJarFromCustomOrPluginRootAndBuildsCommandLine(@TempDir Path tempDir) throws IOException {
        Path pluginRoot = tempDir.resolve("plugin");
        assertThat(PickleFlowServerConnectionProvider.resolveServerJar(null, pluginRoot))
                .isEqualTo(pluginRoot.resolve("server/pickleflow-lsp-server.jar").toAbsolutePath().normalize());

        Path customJar = tempDir.resolve("custom/server.jar");
        assertThat(PickleFlowServerConnectionProvider.resolveServerJar(" " + customJar + " ", pluginRoot))
                .isEqualTo(customJar.toAbsolutePath().normalize());

        Path binDir = Files.createDirectories(tempDir.resolve("jdk/bin"));
        Path javaBin = Files.createFile(binDir.resolve("java"));
        assertThat(javaBin.toFile().setExecutable(true)).isTrue();
        assertThat(PickleFlowServerConnectionProvider.resolveJavaExecutable(tempDir.resolve("jdk").toString(), "Mac OS X"))
                .isEqualTo(javaBin);

        GeneralCommandLine cmd = PickleFlowServerConnectionProvider.buildCommandLine(
                javaBin, customJar, tempDir.toString());
        assertThat(cmd.getExePath()).isEqualTo(javaBin.toString());
        assertThat(cmd.getParametersList().getList()).containsExactly("-jar", customJar.toString());
        assertThat(cmd.getWorkDirectory()).isEqualTo(tempDir.toFile());
    }
}
