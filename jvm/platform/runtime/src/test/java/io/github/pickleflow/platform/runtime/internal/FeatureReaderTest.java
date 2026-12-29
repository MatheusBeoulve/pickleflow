package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.platform.api.FeatureLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void readsSortedFeatureFilesFromDirectoryAndIgnoresOtherFiles() throws IOException {
        Path root = tempDir.resolve("specs");
        Files.createDirectories(root.resolve("sub"));
        Files.writeString(root.resolve("b.feature"), "Feature: B\n", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("sub/a with space.feature"), "Feature: A\n", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("notes.txt"), "not a feature", StandardCharsets.UTF_8);

        List<FeatureReader.Source> sources = FeatureReader.read(
                List.of(
                        new FeatureLocation.Directory(root.toUri()),
                        new FeatureLocation.Directory(tempDir.resolve("missing").toUri())),
                Thread.currentThread().getContextClassLoader(),
                null);

        assertThat(sources).extracting(FeatureReader.Source::path)
                .containsExactly("b.feature", "sub/a with space.feature");
        assertThat(sources).extracting(FeatureReader.Source::uri)
                .containsExactly(root.resolve("b.feature").toUri(), root.resolve("sub/a with space.feature").toUri());
        assertThat(sources.get(0).text()).isEqualTo("Feature: B\n");
    }

    @Test
    void readsFeaturesFromOwnJarAndFallsBackToEntryWithMostKnownFiles() throws Exception {
        Path firstJar = createJar("first.jar", "features/a.feature", "Feature: First\n");
        Path ownJar = createJar("own.jar", "features/b.feature", "Feature: Own\n");
        Path ownDir = tempDir.resolve("own-classes");
        Files.createDirectories(ownDir.resolve("features"));
        Files.writeString(ownDir.resolve("features/c.feature"), "Feature: DirOwn\n", StandardCharsets.UTF_8);

        // Both Path.toUri() (file:///...) and CodeSource-style single-slash (file:/...) must match URLClassLoader roots.
        URI tripleSlashJar = ownJar.toUri();
        URI singleSlashJar = URI.create("file:" + ownJar.toAbsolutePath());

        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {firstJar.toUri().toURL(), ownJar.toUri().toURL(), ownDir.toUri().toURL()}, null)) {
            List<FeatureReader.Source> fromOwn = FeatureReader.read(
                    List.of(new FeatureLocation.Classpath("/features/", List.of("features/b.feature"))),
                    loader,
                    tripleSlashJar);
            assertThat(fromOwn).singleElement().satisfies(source -> {
                assertThat(source.path()).isEqualTo("features/b.feature");
                assertThat(source.uri()).isEqualTo(URI.create("classpath:features/b.feature"));
                assertThat(source.text()).isEqualTo("Feature: Own\n");
            });

            List<FeatureReader.Source> fromMost = FeatureReader.read(
                    List.of(new FeatureLocation.Classpath("\\features\\", List.of("features/a.feature"))),
                    loader,
                    null);
            assertThat(fromMost).singleElement().satisfies(source -> {
                assertThat(source.path()).isEqualTo("features/a.feature");
                assertThat(source.text()).isEqualTo("Feature: First\n");
            });

            for (URI jarOwn : List.of(tripleSlashJar, singleSlashJar)) {
                List<FeatureReader.Source> fallbackToOwnJar = FeatureReader.read(
                        List.of(new FeatureLocation.Classpath("features", List.of("features/missing.feature"))),
                        loader,
                        jarOwn);
                assertThat(fallbackToOwnJar).extracting(FeatureReader.Source::path)
                        .containsExactly("features/b.feature");
            }

            List<FeatureReader.Source> fallbackToOwnDir = FeatureReader.read(
                    List.of(new FeatureLocation.Classpath("features", List.of("features/missing.feature"))),
                    loader,
                    ownDir.toUri());
            assertThat(fallbackToOwnDir).extracting(FeatureReader.Source::path)
                    .containsExactly("features/c.feature");
        }
    }

    @Test
    void readsTheSameJarFromManyThreadsAtOnce() throws Exception {
        Path jar = createJar("shared.jar", "features/shared.feature", "Feature: Shared\n");
        int threads = 8;
        int rounds = 200;
        try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
             ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<?>> readers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                readers.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < rounds; i++) {
                        List<FeatureReader.Source> sources = FeatureReader.read(
                                List.of(new FeatureLocation.Classpath("features",
                                        List.of("features/shared.feature"))),
                                loader, null);
                        assertThat(sources).extracting(FeatureReader.Source::text)
                                .containsExactly("Feature: Shared\n");
                    }
                    return null;
                }));
            }
            for (Future<?> reader : readers) {
                reader.get(60, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void passesThroughPreReadFeaturesAndDeduplicatesPaths() throws IOException {
        Path dir = tempDir.resolve("dir");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("dup.feature"), "Feature: Disk\n", StandardCharsets.UTF_8);

        URI customUri = URI.create("custom://specs/dup");
        List<Feature> parsed = new GherkinParser().read("Feature: PreRead\n", customUri);

        List<FeatureReader.Source> sources = FeatureReader.read(
                List.of(
                        new FeatureLocation.Read("dup.feature", customUri, parsed),
                        new FeatureLocation.Directory(dir.toUri())),
                Thread.currentThread().getContextClassLoader(),
                null);

        assertThat(sources).singleElement().satisfies(source -> {
            assertThat(source.path()).isEqualTo("dup.feature");
            assertThat(source.uri()).isEqualTo(customUri);
            assertThat(source.text()).isNull();
            assertThat(source.features()).isEqualTo(parsed);
        });
    }

    private Path createJar(String name, String entryPath, String content) throws IOException {
        Path jarPath = tempDir.resolve(name);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jarPath))) {
            int slash = entryPath.lastIndexOf('/');
            if (slash > 0) {
                out.putNextEntry(new JarEntry(entryPath.substring(0, slash + 1)));
                out.closeEntry();
            }
            out.putNextEntry(new JarEntry(entryPath));
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jarPath;
    }
}
