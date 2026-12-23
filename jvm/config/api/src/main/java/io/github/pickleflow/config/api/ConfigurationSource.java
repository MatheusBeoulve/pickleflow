package io.github.pickleflow.config.api;

import java.net.URI;

/**
 * URI-addressed source of {@link Configuration} data (for example files, classpath resources, or environment maps).
 */
public interface ConfigurationSource {

    /**
     * Reports whether this source handles the given {@code uri} (by scheme, path extension, or authority).
     *
     * @param uri target configuration URI
     * @return {@code true} if {@link #get(URI)} can load configuration from {@code uri}
     */
    boolean accepts(URI uri);

    /**
     * Loads a {@link Configuration} from {@code uri}.
     *
     * @param uri accepted configuration URI
     * @return the loaded configuration
     */
    Configuration get(URI uri);
}
