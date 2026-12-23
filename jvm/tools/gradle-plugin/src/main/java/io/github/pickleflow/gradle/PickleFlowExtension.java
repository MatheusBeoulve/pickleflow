package io.github.pickleflow.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/**
 * Configuration extension for {@link PickleFlowPlugin} ({@code pickleflow { ... }}).
 *
 * @since 0.1.0
 */
public interface PickleFlowExtension {

    /**
     * @return logical project identifier scoping {@code PROJECT} and {@code PACKAGE} glue (defaults to project path)
     */
    Property<String> getProjectId();

    /**
     * @return whether to index the {@code main} source set as reusable library glue (defaults to {@code false})
     */
    Property<Boolean> getIndexMain();

    /**
     * @return whether to parse and validate feature files in parallel (defaults to {@code true})
     */
    Property<Boolean> getParallel();

    /**
     * A directory of {@code .feature} files read from where it is when the tests run. Unset by default: the features
     * are then the test resources', such as {@code src/test/resources/features/shop/cart.feature}, named by their
     * class path paths ({@code features/shop/cart.feature}, in package {@code features.shop}).
     *
     * @return the directory containing test {@code .feature} files, if not the test resources
     */
    DirectoryProperty getFeatureDir();

    /**
     * @return optional non-file feature URIs handled by {@code FeatureSource} SPI implementations
     */
    ListProperty<String> getFeatureUris();

    /**
     * @return optional classpath prefixes when auto-discovering features
     */
    ListProperty<String> getClasspathPrefixes();
}
