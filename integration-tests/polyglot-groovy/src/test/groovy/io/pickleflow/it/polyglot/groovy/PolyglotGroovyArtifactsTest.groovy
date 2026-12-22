package io.pickleflow.it.polyglot.groovy

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

import static org.assertj.core.api.Assertions.assertThat

class PolyglotGroovyArtifactsTest {

    @Test
    void generatesJandexIndexAndBytecodeForGroovyWithoutApt() {
        Path out = Path.of('build/generated/pickleflow/test')
        assertThat(Files.isRegularFile(out.resolve('META-INF/jandex.idx'))).isTrue()
        assertThat(Files.isRegularFile(out.resolve('META-INF/pickleflow/vocabulary.json'))).isTrue()
        assertThat(Files.isRegularFile(out.resolve('io/pickleflow/it/polyglot/groovy/GroovySteps__PickleFlow.class'))).isTrue()
        Path aptDir = Path.of('build/generated/sources/annotationProcessor')
        if (Files.isDirectory(aptDir)) {
            Files.walk(aptDir).withCloseable { stream ->
                assertThat(stream.noneMatch { Files.isRegularFile(it) }).isTrue()
            }
        }
    }
}
