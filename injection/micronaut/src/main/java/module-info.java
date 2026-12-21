/**
 * Micronaut {@link io.micronaut.context.ApplicationContext} implementation of
 * {@link io.pickleflow.injection.api.ObjectContainer} and {@link io.pickleflow.injection.api.Lifetime}.
 */
module io.pickleflow.injection.micronaut {
    requires transitive io.pickleflow.injection.api;
    requires transitive io.micronaut.micronaut_core;
    requires transitive io.micronaut.micronaut_inject;
    requires transitive jakarta.inject;

    exports io.pickleflow.injection.micronaut;
}
