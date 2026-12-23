/**
 * Guice 7 implementation of {@link io.github.pickleflow.injection.api.ObjectContainer} and
 * {@link io.github.pickleflow.injection.api.Lifetime}.
 */
module io.github.pickleflow.injection.guice {
    requires transitive io.github.pickleflow.injection.api;
    requires transitive com.google.guice;
    requires transitive jakarta.inject;

    exports io.github.pickleflow.injection.guice;
}
