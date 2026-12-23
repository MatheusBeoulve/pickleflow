/**
 * Micronaut {@link io.micronaut.context.ApplicationContext} implementation of
 * {@link io.github.pickleflow.injection.api.ObjectContainer} and {@link io.github.pickleflow.injection.api.Lifetime}.
 */
module io.github.pickleflow.injection.micronaut {
    requires transitive io.github.pickleflow.injection.api;
    requires transitive io.micronaut.micronaut_core;
    requires transitive io.micronaut.micronaut_inject;
    requires transitive jakarta.inject;

    exports io.github.pickleflow.injection.micronaut;
}
