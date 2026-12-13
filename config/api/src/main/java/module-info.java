/**
 * Configuration contracts: read-only {@link io.pickleflow.config.api.Configuration} lookup and URI-addressed
 * {@link io.pickleflow.config.api.ConfigurationSource}s.
 */
module io.pickleflow.config.api {
    requires transitive org.jspecify;

    exports io.pickleflow.config.api;
}
