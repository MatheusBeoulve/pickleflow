package com.example.bookstore.wishlists

import org.junit.jupiter.api.Test

import java.nio.file.Path

import static org.assertj.core.api.Assertions.assertThat

/** The indexer reads Groovy's bytecode, leaving out what Groovy generates for GroovyObject. */
class BuildOutputTest {

    @Test
    void indexesGroovyGlue() {
        Path generated = Path.of('build/generated/pickleflow/test')
        assertThat(generated.resolve('com/example/bookstore/wishlists/WishlistSteps__PickleFlow.class')).isRegularFile()
        assertThat(generated.resolve('com/example/bookstore/wishlists/WishlistNotifications__PickleFlow.class'))
                .isRegularFile()
    }
}
