/**
 * Guice 7 implementation of {@link io.pickleflow.injection.api.ObjectContainer} and
 * {@link io.pickleflow.injection.api.Lifetime}.
 */
module io.pickleflow.injection.guice {
    requires transitive io.pickleflow.injection.api;
    requires transitive com.google.guice;
    requires transitive jakarta.inject;

    exports io.pickleflow.injection.guice;
}
