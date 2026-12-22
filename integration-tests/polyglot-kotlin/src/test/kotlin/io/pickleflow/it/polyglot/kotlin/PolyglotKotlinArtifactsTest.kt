package io.pickleflow.it.polyglot.kotlin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class PolyglotKotlinArtifactsTest {

    @Test
    fun generatesJandexIndexAndBytecodeWithoutKapt() {
        val out = Path.of("build/generated/pickleflow/test")
        assertThat(out.resolve("META-INF/jandex.idx")).isRegularFile()
        assertThat(out.resolve("META-INF/pickleflow/vocabulary.json")).isRegularFile()
        assertThat(out.resolve("META-INF/pickleflow/bindings.json")).isRegularFile()
        assertThat(out.resolve("io/pickleflow/it/polyglot/kotlin/KotlinSteps__PickleFlow.class")).isRegularFile()
        assertThat(out.resolve("io/pickleflow/it/polyglot/kotlin/KotlinStaticSteps__PickleFlow.class")).isRegularFile()
        assertThat(Files.exists(Path.of("build/generated/source/kapt"))).isFalse()
    }
}
