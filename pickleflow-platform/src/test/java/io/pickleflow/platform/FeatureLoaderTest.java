package io.pickleflow.platform;

import io.pickleflow.gherkin.model.Feature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeatureLoaderTest {

    @Test
    void loadsClasspathDirectoriesWithAndWithoutTrailingSlashInSortedOrder() {
        ClassLoader cl = FeatureLoaderTest.class.getClassLoader();

        List<Feature> withoutSlash = FeatureLoader.load(cl, List.of("classpath:loader-features"));
        List<Feature> withSlash = FeatureLoader.load(cl, List.of("classpath:loader-features/"));

        assertThat(withoutSlash).extracting(Feature::name).containsExactly("First", "Second");
        assertThat(withSlash).extracting(Feature::name).containsExactly("First", "Second");
    }

    @Test
    void loadsFilesystemDirectoriesViaPathAndFileUriIgnoringNonFeatureFiles(@TempDir Path tempDir)
            throws IOException {
        Path nested = Files.createDirectories(tempDir.resolve("nested"));
        Files.writeString(tempDir.resolve("01-alpha.feature"), """
                Feature: Alpha
                  Scenario: One
                    Given a step
                """);
        Files.writeString(nested.resolve("02-beta.feature"), """
                Feature: Beta
                  Scenario: Two
                    Given another step
                """);
        Files.writeString(tempDir.resolve("README.txt"), "Not a feature file");

        ClassLoader cl = FeatureLoaderTest.class.getClassLoader();
        List<Feature> byPath = FeatureLoader.load(cl, List.of(tempDir.toString()));
        List<Feature> byFileUri = FeatureLoader.load(cl, List.of(tempDir.toUri().toString()));

        assertThat(byPath).extracting(Feature::name).containsExactly("Alpha", "Beta");
        assertThat(byFileUri).extracting(Feature::name).containsExactly("Alpha", "Beta");
    }

    @Test
    void failsClearlyOnMissingResourceOrEmptyDirectory(@TempDir Path emptyDir) {
        ClassLoader cl = FeatureLoaderTest.class.getClassLoader();

        assertThatThrownBy(() -> FeatureLoader.load(cl, List.of("classpath:nonexistent-features-dir")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Feature resource not found");

        assertThatThrownBy(() -> FeatureLoader.load(cl, List.of(emptyDir.toString())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No .feature files found in directory");
    }
}
