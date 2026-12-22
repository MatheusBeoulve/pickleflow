package com.example.bookstore.giftcards

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/** The indexer reads Kotlin's bytecode: no kapt runs, and every glue class gets its bridge. */
class BuildOutputTest {

    private val generated = Path.of("build/generated/pickleflow/test")

    @Test
    fun indexesKotlinClassesAndObjectsWithoutKapt() {
        assertThat(generated.resolve("com/example/bookstore/giftcards/GiftCardSteps__PickleFlow.class")).isRegularFile()
        assertThat(generated.resolve("com/example/bookstore/giftcards/FraudChecks__PickleFlow.class")).isRegularFile()
        assertThat(Files.exists(Path.of("build/generated/source/kapt"))).isFalse()
    }
}
