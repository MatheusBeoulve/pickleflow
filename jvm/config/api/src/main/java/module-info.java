/**
 * Configuration contracts: read-only {@link io.github.pickleflow.config.api.Configuration} lookup and URI-addressed
 * {@link io.github.pickleflow.config.api.ConfigurationSource}s.
 */
module io.github.pickleflow.config.api {
    requires transitive org.jspecify;

    exports io.github.pickleflow.config.api;
}
