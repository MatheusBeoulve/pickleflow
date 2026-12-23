package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.Feature;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * Where the features of an {@link ExecutableSpecification} are. A feature file is named by its path there, such as
 * {@code features/shop/cart.feature}: its directories make its package, and its nodes' ids start with it.
 *
 * @since 0.1.0
 */
public sealed interface FeatureLocation {

    /**
     * The {@code .feature} resources under a class path directory, read when a run starts: those of the class path
     * entries holding the files the compilation found there, so that files added since run too.
     *
     * @param directory the directory, such as {@code features}, or empty for the entries' roots
     * @param files     the files found there when compiling, by their paths from the class path's root
     * @since 0.1.0
     */
    record Classpath(String directory, List<String> files) implements FeatureLocation {

        /**
         * @throws NullPointerException if a component or file is {@code null}
         */
        public Classpath {
            Objects.requireNonNull(directory, "directory");
            files = List.copyOf(files);
        }
    }

    /**
     * The {@code .feature} files under a directory, read when a run starts.
     *
     * @param directory the directory, as a {@code file:} URI
     * @since 0.1.0
     */
    record Directory(URI directory) implements FeatureLocation {

        /**
         * @throws NullPointerException if {@code directory} is {@code null}
         */
        public Directory {
            Objects.requireNonNull(directory, "directory");
        }
    }

    /**
     * Features read when compiling, such as by a {@code FeatureSource}: they run as they were then.
     *
     * @param path     their path, as a file's
     * @param uri      where they were read
     * @param features the features
     * @since 0.1.0
     */
    record Read(String path, URI uri, List<Feature> features) implements FeatureLocation {

        /**
         * @throws NullPointerException if a component or feature is {@code null}
         */
        public Read {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(uri, "uri");
            features = List.copyOf(features);
        }
    }
}
