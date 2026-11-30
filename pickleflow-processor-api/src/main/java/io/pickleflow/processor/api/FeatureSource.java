package io.pickleflow.processor.api;

import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Feature;

import java.util.List;
import java.util.Optional;

/**
 * Supplies the features the processor compiles. The processor does not look for features itself: it compiles what
 * every {@code FeatureSource} on the annotation processor path (found through {@code ServiceLoader}) returns. The
 * processor ships one reading every {@code .feature} file of the compilation's resources.
 */
public interface FeatureSource {

    /**
     * Reads the features of this compilation, in a stable order.
     *
     * @param environment what the compilation can read, and the Gherkin rules to parse with
     * @return the features found, each with a {@link Feature#sourceUri()} that does not depend on where the build runs
     *         (the default source records them as {@code classpath:} URIs); empty when there are none
     * @throws IllegalArgumentException if a feature cannot be read
     */
    List<Feature> features(Environment environment);

    /** What a {@link FeatureSource} can use while the processor runs. */
    interface Environment {

        /**
         * @return the Gherkin facade, with this compilation's dialects and DocString languages
         */
        Gherkin gherkin();

        /**
         * @param path a resource path relative to the compilation's resource roots (no leading {@code /}); empty for
         *             every root
         * @return the paths of the {@code .feature} files at or under {@code path}, sorted; {@code path} itself
         *         when it names a file
         */
        List<String> list(String path);

        /**
         * @param path a resource path relative to the compilation's resource roots
         * @return the resource's text, or empty when no root holds it
         */
        Optional<String> read(String path);

    }
}
