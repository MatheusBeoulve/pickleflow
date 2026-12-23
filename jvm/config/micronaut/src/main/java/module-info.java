/**
 * Micronaut {@link io.micronaut.core.value.PropertyResolver} implementation of
 * {@link io.pickleflow.config.api.Configuration}.
 */
module io.pickleflow.config.micronaut {
    requires transitive io.pickleflow.config.api;
    requires transitive io.micronaut.micronaut_core;

    exports io.pickleflow.config.micronaut;
}
