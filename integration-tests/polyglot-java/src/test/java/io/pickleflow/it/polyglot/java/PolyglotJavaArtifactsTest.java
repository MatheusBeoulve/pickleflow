package io.pickleflow.it.polyglot.java;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PolyglotJavaArtifactsTest {

    @Test
    void emitsJandexIndexBytecodeAndJsonWithoutAnnotationProcessor() throws Exception {
        Path out = Path.of("build/generated/pickleflow/test");
        assertThat(out.resolve("META-INF/jandex.idx")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/project.txt")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/vocabulary.json")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/bindings.json")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/diagnostics.json")).isRegularFile();
        assertThat(out.resolve("META-INF/services/io.pickleflow.platform.api.ExecutableSpecification")).isRegularFile();
        assertThat(out.resolve("io/pickleflow/it/polyglot/java/JavaGlueSteps__PickleFlow.class")).isRegularFile();
        assertThat(out.resolve("io/pickleflow/it/polyglot/java/JavaRetry__Tag.class")).isRegularFile();
        Path aptDir = Path.of("build/generated/sources/annotationProcessor");
        if (Files.isDirectory(aptDir)) {
            try (var stream = Files.walk(aptDir)) {
                assertThat(stream.noneMatch(Files::isRegularFile)).isTrue();
            }
        }
    }
}
