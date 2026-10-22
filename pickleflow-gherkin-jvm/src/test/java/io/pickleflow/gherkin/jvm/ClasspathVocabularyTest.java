package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.api.tag.contract.TagTypeReaderContract;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClasspathVocabularyTest {

    @AfterEach
    void resetCache() {
        ClasspathVocabulary.clearCache();
    }

    @Test
    void scanPopulatesOriginAndSurvivesVocabulariesRoundTrip() {
        ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan();
        GherkinVocabulary.Origin origin = scan.vocabulary().origin();

        assertThat(origin).isNotNull();
        assertThat(origin.producer()).startsWith("PickleFlow");
        assertThat(Instant.parse(origin.exportedAt())).isBeforeOrEqualTo(Instant.now().plusSeconds(1));
        assertThat(origin.fingerprint()).startsWith("sha256:").hasSize(71);
        assertThat(scan.fingerprint()).isEqualTo(origin.fingerprint());
        assertThat(scan.fingerprint()).isEqualTo(ClasspathVocabulary.fingerprint());
        assertThat(scan.fingerprint()).isEqualTo(ClasspathVocabulary.fingerprint((ClassLoader) null));
        assertThat(ClasspathVocabulary.scan((ClassLoader) null).fingerprint()).isEqualTo(scan.fingerprint());
        assertThat(ClasspathVocabulary.scanIfChanged(scan.vocabulary())).isEmpty();
        assertThat(ClasspathVocabulary.scanIfChanged(scan.fingerprint())).isEmpty();

        Vocabularies.Reading roundTrip = Vocabularies.read(Vocabularies.write(scan.vocabulary()));
        assertThat(roundTrip.problems()).isEmpty();
        assertThat(roundTrip.vocabulary().origin()).isEqualTo(origin);
        assertThat(roundTrip.vocabulary().tagTypes())
                .contains(TagTypes.of(TagTypeReaderContract.Retry.class), TagTypes.of(TagTypeReaderContract.Owner.class));
        assertThat(scan.vocabulary().tagTypes().stream().map(TagType::name)).contains("Retry", "Owner");
        assertThat(scan.tagClasses())
                .containsEntry("Retry", TagTypeReaderContract.Retry.class.getName())
                .containsEntry("Owner", TagTypeReaderContract.Owner.class.getName());
        assertThat(scan.tagClass("@Retry")).contains(TagTypeReaderContract.Retry.class.getName());
        assertThat(scan.tagClass("Dono")).contains(TagTypeReaderContract.Owner.class.getName());
        assertThat(scan.tagClass("@missing")).isEmpty();
    }

    @Test
    void fingerprintIgnoresUnrelatedFilesAndIsDeterministic(@TempDir Path dir) throws IOException {
        Path feature = dir.resolve("features/checkout.feature");
        Files.createDirectories(feature.getParent());
        Files.writeString(feature, "Feature: Checkout\n  Scenario: Initial\n    Given a step\n");

        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toUri().toURL()}, getClass().getClassLoader())) {
            String fpLoader1 = ClasspathVocabulary.fingerprint(loader);
            String fpLoader2 = ClasspathVocabulary.fingerprint(loader);
            String fpRoots1 = ClasspathVocabulary.fingerprint(List.of(dir));

            assertThat(fpLoader1).isEqualTo(fpLoader2);

            Files.writeString(feature, "Feature: Checkout Updated\n  Scenario: Changed\n    Given another step\n");
            Files.writeString(dir.resolve("notes.txt"), "unrelated notes");

            assertThat(ClasspathVocabulary.fingerprint(loader)).isEqualTo(fpLoader1);
            assertThat(ClasspathVocabulary.fingerprint(List.of(dir))).isEqualTo(fpRoots1);
        }

        assertThatThrownBy(() -> ClasspathVocabulary.fingerprint((List<Path>) null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void fingerprintDetectsClassFileServiceFileJarAndParentChanges(@TempDir Path temp) throws Exception {
        Path classesDir = Files.createDirectories(temp.resolve("classes"));
        Path jarFile = temp.resolve("ext.jar");
        writeJar(jarFile, "one.txt", new byte[]{1, 2, 3});

        try (URLClassLoader appChild = new URLClassLoader(
                new URL[]{classesDir.toUri().toURL(), jarFile.toUri().toURL()}, getClass().getClassLoader());
                URLClassLoader sibling = new URLClassLoader(
                        new URL[]{classesDir.toUri().toURL(), jarFile.toUri().toURL()}, getClass().getClassLoader());
                URLClassLoader isolatedParent = new URLClassLoader(
                        new URL[]{classesDir.toUri().toURL(), jarFile.toUri().toURL()}, null)) {
            String baseline = ClasspathVocabulary.fingerprint(appChild);
            assertThat(ClasspathVocabulary.fingerprint(sibling)).isEqualTo(baseline);
            assertThat(ClasspathVocabulary.fingerprint(isolatedParent)).isNotEqualTo(baseline);

            Path classFile = Files.createDirectories(classesDir.resolve("com/acme")).resolve("Sample.class");
            Files.write(classFile, new byte[]{1, 2, 3});
            String withClass = ClasspathVocabulary.fingerprint(appChild);
            assertThat(withClass).isNotEqualTo(baseline);

            Files.write(classFile, new byte[]{1, 2, 3, 4});
            String modifiedClass = ClasspathVocabulary.fingerprint(appChild);
            assertThat(modifiedClass).isNotEqualTo(withClass);

            Files.delete(classFile);
            assertThat(ClasspathVocabulary.fingerprint(appChild)).isEqualTo(baseline);

            Path services = Files.createDirectories(classesDir.resolve("META-INF/services"));
            Path serviceFile = services.resolve("io.pickleflow.example.Service");
            Files.writeString(serviceFile, "io.pickleflow.Foo\n");
            String serviceFoo = ClasspathVocabulary.fingerprint(appChild);
            assertThat(serviceFoo).isNotEqualTo(baseline);

            Files.writeString(serviceFile, "io.pickleflow.Bar\n");
            String serviceBar = ClasspathVocabulary.fingerprint(appChild);
            assertThat(serviceBar).isNotEqualTo(serviceFoo);
            Files.delete(serviceFile);
            assertThat(ClasspathVocabulary.fingerprint(appChild)).isEqualTo(baseline);

            writeJar(jarFile, "two.txt", new byte[]{1, 2, 3, 4, 5, 6});
            assertThat(ClasspathVocabulary.fingerprint(appChild)).isNotEqualTo(baseline);
        }
    }

    @Test
    void scanIfChangedSkipsWhenUnchangedAndRescansOnClasspathChange(@TempDir Path dir) throws IOException {
        Path serviceFile = Files.createDirectories(dir.resolve("META-INF/services"))
                .resolve("io.pickleflow.example.Marker");
        Files.writeString(serviceFile, "v1\n");

        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toUri().toURL()}, getClass().getClassLoader())) {
            ClasspathVocabulary.Scan first = ClasspathVocabulary.scan(loader);
            assertThat(first.vocabulary().valueSyntax()).isEqualTo(ValueSyntax.DEFAULT);

            assertThat(ClasspathVocabulary.scanIfChanged(loader, first.vocabulary())).isEmpty();
            assertThat(ClasspathVocabulary.scanIfChanged(loader, first.fingerprint())).isEmpty();
            assertThat(ClasspathVocabulary.scanIfChanged(loader, (GherkinVocabulary) null)).isPresent();
            assertThat(ClasspathVocabulary.scanIfChanged(loader, "sha256:stale")).isPresent();

            GherkinVocabulary noOrigin = first.vocabulary().toBuilder().origin(null).build();
            assertThat(ClasspathVocabulary.scanIfChanged(loader, noOrigin)).isPresent();

            Files.delete(serviceFile);
            Optional<ClasspathVocabulary.Scan> updated = ClasspathVocabulary.scanIfChanged(loader, first.vocabulary());
            assertThat(updated).isPresent();
            assertThat(updated.get().fingerprint()).isNotEqualTo(first.fingerprint());
        }
    }

    @Test
    void cachedReusesScanAcrossCallsAndIdenticalLoadersAndRefreshesOnChange(@TempDir Path dir) throws IOException {
        Path serviceFile = Files.createDirectories(dir.resolve("META-INF/services"))
                .resolve("io.pickleflow.example.Marker");
        Files.writeString(serviceFile, "v1\n");

        ClasspathVocabulary.clearCache();
        assertThat(ClasspathVocabulary.cacheSize()).isZero();

        ClasspathVocabulary.Scan first;
        try (URLClassLoader loaderA = new URLClassLoader(new URL[]{dir.toUri().toURL()}, getClass().getClassLoader())) {
            first = ClasspathVocabulary.cached(loaderA);
            ClasspathVocabulary.Scan second = ClasspathVocabulary.cached(loaderA);
            assertThat(second).isSameAs(first);
            assertThat(ClasspathVocabulary.cacheSize()).isEqualTo(1);
        }

        try (URLClassLoader loaderB = new URLClassLoader(new URL[]{dir.toUri().toURL()}, getClass().getClassLoader())) {
            assertThat(ClasspathVocabulary.cached(loaderB)).isSameAs(first);
            assertThat(ClasspathVocabulary.cacheSize()).isEqualTo(1);

            Files.writeString(serviceFile, "v2-updated\n");
            ClasspathVocabulary.Scan refreshed = ClasspathVocabulary.cached(loaderB);
            assertThat(refreshed).isNotSameAs(first);
            assertThat(refreshed.fingerprint()).isNotEqualTo(first.fingerprint());
            assertThat(ClasspathVocabulary.cacheSize()).isEqualTo(2);
        }
    }

    @Test
    void fingerprintAndCacheHitLatencyAreFast() {
        for (int i = 0; i < 10; i++) {
            ClasspathVocabulary.fingerprint();
            ClasspathVocabulary.cached();
        }

        int runs = 25;
        long[] fpNanos = new long[runs];
        long[] cachedNanos = new long[runs];
        for (int i = 0; i < runs; i++) {
            long t0 = System.nanoTime();
            ClasspathVocabulary.fingerprint();
            fpNanos[i] = System.nanoTime() - t0;

            long t1 = System.nanoTime();
            ClasspathVocabulary.cached();
            cachedNanos[i] = System.nanoTime() - t1;
        }
        Arrays.sort(fpNanos);
        Arrays.sort(cachedNanos);
        double fpMedianMs = fpNanos[runs / 2] / 1_000_000.0;
        double cachedMedianMs = cachedNanos[runs / 2] / 1_000_000.0;
        System.out.println("ClasspathVocabulary median: fingerprint=" + fpMedianMs + " ms, cached="
                + cachedMedianMs + " ms");

        assertThat(fpMedianMs).isLessThan(50.0);
        assertThat(cachedMedianMs).isLessThan(50.0);
    }

    @Test
    void scanRootsIsIsolatedFromHostClasspathAndHandlesEmptyRoots(@TempDir Path emptyDir) {
        assertThat(ClassFileTagTypes.scan(List.of()).tagTypes()).isEmpty();
        assertThat(ClassFileTagTypes.scan(List.of()).byClass()).isEmpty();
        assertThat(ClassFileTagTypes.scan(List.of(emptyDir)).tagTypes()).isEmpty();
        assertThat(ClassFileTagTypes.scan(List.of(emptyDir)).byClass()).isEmpty();

        for (List<Path> roots : List.of(List.<Path>of(), List.of(emptyDir))) {
            ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan(roots);
            assertThat(scan.problems()).isEmpty();
            assertThat(scan.tagClasses()).isEmpty();
            assertThat(scan.vocabulary().tagTypes()).isEmpty();
            assertThat(scan.vocabulary().docStringTypes()).isEmpty();
            assertThat(scan.vocabulary().dialects()).isEqualTo(GherkinDialects.builtIn());
            assertThat(scan.vocabulary().valueSyntax()).isEqualTo(ValueSyntax.DEFAULT);
            assertThat(scan.fingerprint()).isEqualTo(ClasspathVocabulary.fingerprint(roots));
        }

        assertThatThrownBy(() -> ClasspathVocabulary.scan((List<Path>) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ClassFileTagTypes.scan((List<Path>) null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void scanRootsReadsTagsAndTagClassesAndReleasesJarHandles(@TempDir Path tempDir) throws Exception {
        Path contractRoot = Path.of(TagTypeReaderContract.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path jarFile = tempDir.resolve("extra.jar");
        writeJar(jarFile, "marker.txt", new byte[]{1, 2, 3});

        List<Path> roots = List.of(contractRoot, tempDir, jarFile);
        ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan(roots);

        assertThat(scan.vocabulary().tagTypes().stream().map(TagType::name))
                .contains("Retry", "Owner", "Lock", "Issues", "Audit", "CustomNamed");
        assertThat(scan.tagClasses())
                .containsEntry("Retry", TagTypeReaderContract.Retry.class.getName())
                .containsEntry("Owner", TagTypeReaderContract.Owner.class.getName())
                .containsEntry("CustomNamed", TagTypeReaderContract.Composed.class.getName());
        assertThat(scan.tagClass("@Dono")).contains(TagTypeReaderContract.Owner.class.getName());
        assertThat(scan.tagClass("owner")).contains(TagTypeReaderContract.Owner.class.getName());
        assertThat(scan.tagClass("@RETRY")).contains(TagTypeReaderContract.Retry.class.getName());
        assertThat(scan.vocabulary().valueSyntax()).isEqualTo(ValueSyntax.DEFAULT);
        assertThat(scan.fingerprint()).isEqualTo(ClasspathVocabulary.fingerprint(roots));

        Files.delete(jarFile);
        assertThat(Files.exists(jarFile)).isFalse();
    }

    @Test
    void scanIfChangedAndCachedWorkForExplicitRoots(@TempDir Path dir) throws IOException {
        Path serviceFile = Files.createDirectories(dir.resolve("META-INF/services"))
                .resolve("io.pickleflow.example.Marker");
        Files.writeString(serviceFile, "v1\n");
        List<Path> roots = List.of(dir);

        ClasspathVocabulary.Scan first = ClasspathVocabulary.scan(roots);

        assertThat(ClasspathVocabulary.scanIfChanged(roots, first.vocabulary())).isEmpty();
        assertThat(ClasspathVocabulary.scanIfChanged(roots, first.fingerprint())).isEmpty();
        assertThat(ClasspathVocabulary.scanIfChanged(roots, (GherkinVocabulary) null)).isPresent();
        assertThat(ClasspathVocabulary.scanIfChanged(roots, "sha256:other")).isPresent();

        ClasspathVocabulary.clearCache();
        ClasspathVocabulary.Scan cachedFirst = ClasspathVocabulary.cached(roots);
        ClasspathVocabulary.Scan cachedSecond = ClasspathVocabulary.cached(roots);
        assertThat(cachedSecond).isSameAs(cachedFirst);

        Files.writeString(serviceFile, "v2-updated\n");
        Optional<ClasspathVocabulary.Scan> updated = ClasspathVocabulary.scanIfChanged(roots, first.vocabulary());
        assertThat(updated).isPresent();
        assertThat(updated.get().fingerprint()).isNotEqualTo(first.fingerprint());

        ClasspathVocabulary.Scan refreshedCache = ClasspathVocabulary.cached(roots);
        assertThat(refreshedCache).isNotSameAs(cachedFirst);
        assertThat(refreshedCache.fingerprint()).isEqualTo(updated.get().fingerprint());
    }

    private static void writeJar(Path jarPath, String entryName, byte[] content) throws IOException {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jarPath))) {
            out.putNextEntry(new JarEntry(entryName));
            out.write(content);
            out.closeEntry();
        }
    }
}
