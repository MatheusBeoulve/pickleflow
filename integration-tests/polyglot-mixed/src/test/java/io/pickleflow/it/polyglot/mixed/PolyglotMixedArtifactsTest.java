package io.pickleflow.it.polyglot.mixed;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PolyglotMixedArtifactsTest {

    @Test
    void indexesAllThreeLanguagesIntoOneJandexAndSpecification() throws Exception {
        Path out = Path.of("build/generated/pickleflow/test");
        assertThat(out.resolve("META-INF/jandex.idx")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/vocabulary.json")).isRegularFile();
        assertThat(out.resolve("META-INF/pickleflow/bindings.json")).isRegularFile();
        assertThat(out.resolve("io/pickleflow/it/polyglot/mixed/MixedJavaGlue__PickleFlow.class")).isRegularFile();
        assertThat(out.resolve("io/pickleflow/it/polyglot/mixed/MixedKotlinGlue__PickleFlow.class")).isRegularFile();
        assertThat(out.resolve("io/pickleflow/it/polyglot/mixed/MixedGroovyGlue__PickleFlow.class")).isRegularFile();
        Path aptDir = Path.of("build/generated/sources/annotationProcessor");
        if (Files.isDirectory(aptDir)) {
            try (var stream = Files.walk(aptDir)) {
                assertThat(stream.noneMatch(Files::isRegularFile)).isTrue();
            }
        }
        assertThat(Files.exists(Path.of("build/generated/source/kapt"))).isFalse();
    }
}
