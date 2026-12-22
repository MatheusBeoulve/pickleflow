package io.pickleflow.it.consumer;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PublishedArtifactsTest {

    @Test
    void rootPublishedProjectsAndBomIncludeInterchangeRequiredByCli() throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        while (repoRoot != null && !Files.isRegularFile(repoRoot.resolve("settings.gradle.kts"))) {
            repoRoot = repoRoot.getParent();
        }
        assertThat(repoRoot).isNotNull();
        String rootBuild = Files.readString(repoRoot.resolve("build.gradle.kts"), StandardCharsets.UTF_8);
        String bomBuild = Files.readString(repoRoot.resolve("bom/build.gradle.kts"), StandardCharsets.UTF_8);

        assertThat(rootBuild).contains("\":pickleflow-interchange\"");
        assertThat(bomBuild).contains("project(\":pickleflow-interchange\")");
    }
}
