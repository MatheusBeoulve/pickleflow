/**
 * Micronaut {@link io.micronaut.core.value.PropertyResolver} implementation of
 * {@link io.github.pickleflow.config.api.Configuration}.
 */
module io.github.pickleflow.config.micronaut {
    requires transitive io.github.pickleflow.config.api;
    requires transitive io.micronaut.micronaut_core;

    exports io.github.pickleflow.config.micronaut;
}
