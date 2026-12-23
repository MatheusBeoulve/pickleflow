package io.github.pickleflow.it.consumer;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PublishedArtifactsTest {

    @Test
    void publishedBomManagesInterchangeRequiredByCliAndTheRepositoryHoldsIt() throws IOException {
        Path repository = Path.of(System.getProperty("pickleflow.consumer.repo"));

        List<Path> bomPoms = poms(repository, "pickleflow-bom");
        assertThat(bomPoms).isNotEmpty();
        for (Path bom : bomPoms) {
            assertThat(Files.readString(bom, StandardCharsets.UTF_8))
                    .contains("<artifactId>pickleflow-interchange</artifactId>")
                    .contains("<artifactId>pickleflow-cli</artifactId>");
        }
        assertThat(poms(repository, "pickleflow-interchange")).isNotEmpty();
    }

    private static List<Path> poms(Path repository, String artifactId) throws IOException {
        try (Stream<Path> files = Files.walk(repository)) {
            return files.filter(file -> file.getParent().getParent() != null
                            && file.getParent().getParent().getFileName().toString().equals(artifactId)
                            && file.getFileName().toString().endsWith(".pom"))
                    .toList();
        }
    }
}
