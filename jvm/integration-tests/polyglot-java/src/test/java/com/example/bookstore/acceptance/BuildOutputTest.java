package com.example.bookstore.acceptance;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What the PickleFlow indexer made of this module, checked where a team would notice it going wrong. */
class BuildOutputTest {

    private static final Path GENERATED = Path.of("build/generated/pickleflow/test");

    @Test
    void onlyThisModuleRunsFeatures() throws Exception {
        List<URL> specifications = Collections.list(getClass().getClassLoader()
                .getResources("META-INF/services/io.github.pickleflow.platform.api.ExecutableSpecification"));

        // The testkit's jar ships an example feature, but no specification that would run it here.
        assertThat(specifications).singleElement().asString()
                .contains("build/generated/pickleflow/test");
    }

    @Test
    void theTagsOfTheMainClassesAreIndexedWithTheTests() {
        assertThat(GENERATED.resolve("com/example/bookstore/acceptance/support/SignedIn__Tag.class")).isRegularFile();
        assertThat(GENERATED.resolve("com/example/bookstore/acceptance/ReviewSteps__PickleFlow.class")).isRegularFile();
    }
}
