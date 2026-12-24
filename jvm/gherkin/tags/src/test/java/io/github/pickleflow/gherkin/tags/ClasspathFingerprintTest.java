package io.github.pickleflow.gherkin.tags;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/** What a classpath fingerprint follows, so it changes exactly when what a scan would read changes. */
class ClasspathFingerprintTest {

    @Test
    void aMissingRootHasAFingerprintOfItsOwn(@TempDir Path dir) throws IOException {
        Path missing = dir.resolve("gone");
        String whileMissing = ClasspathFingerprint.ofPaths(List.of(missing));

        assertThat(ClasspathFingerprint.ofPaths(List.of(missing))).isEqualTo(whileMissing);
        Files.createDirectory(missing);
        assertThat(ClasspathFingerprint.ofPaths(List.of(missing))).isNotEqualTo(whileMissing);
    }

    @Test
    void aLinkedRootFollowsWhatItLinksTo(@TempDir Path dir) throws IOException {
        Path target = Files.createDirectory(dir.resolve("classes"));
        Path link = dir.resolve("link");
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException e) {
            assumeThat(false).as("symbolic links are not supported here").isTrue();
        }
        String before = ClasspathFingerprint.ofPaths(List.of(link));

        Files.writeString(target.resolve("A.class"), "a");

        assertThat(ClasspathFingerprint.ofPaths(List.of(link))).isNotEqualTo(before);
    }

    @Test
    void aRootThatIsAFileCountsByItsContent(@TempDir Path dir) throws IOException {
        Path jar = Files.writeString(dir.resolve("glue.jar"), "one");
        String before = ClasspathFingerprint.ofPaths(List.of(jar));

        Files.writeString(jar, "two, longer");

        assertThat(ClasspathFingerprint.ofPaths(List.of(jar))).isNotEqualTo(before);
        assertThat(ClasspathFingerprint.ofPaths(List.of(jar, jar.getParent().resolve("glue.jar"))))
                .as("a root given twice counts once").isEqualTo(ClasspathFingerprint.ofPaths(List.of(jar)));
    }

    @Test
    void aLoaderOfRemoteUrlsCountsThemByAddress() throws IOException {
        URL a = URI.create("https://example.invalid/a.jar").toURL();
        URL b = URI.create("https://example.invalid/b.jar").toURL();
        try (URLClassLoader first = new URLClassLoader(new URL[] {a}, null);
             URLClassLoader same = new URLClassLoader(new URL[] {a}, null);
             URLClassLoader other = new URLClassLoader(new URL[] {b}, null)) {
            assertThat(ClasspathFingerprint.of(first)).isEqualTo(ClasspathFingerprint.of(same))
                    .isNotEqualTo(ClasspathFingerprint.of(other));
        }
    }

    @Test
    void withoutALoaderTheThreadsContextLoaderCounts(@TempDir Path dir) throws IOException {
        Thread thread = Thread.currentThread();
        ClassLoader saved = thread.getContextClassLoader();
        try (URLClassLoader context = new URLClassLoader(new URL[] {dir.toUri().toURL()}, null)) {
            thread.setContextClassLoader(context);
            String before = ClasspathFingerprint.of(null);

            Files.writeString(dir.resolve("B.class"), "b");

            assertThat(ClasspathFingerprint.of(null)).isNotEqualTo(before);
        } finally {
            thread.setContextClassLoader(saved);
        }
    }
}
