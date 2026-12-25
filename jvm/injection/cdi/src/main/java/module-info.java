/**
 * Jakarta CDI SE implementation of {@link io.github.pickleflow.injection.api.ObjectContainer} and
 * {@link io.github.pickleflow.injection.api.Lifetime}.
 */
module io.github.pickleflow.injection.cdi {
    requires transitive io.github.pickleflow.injection.api;
    requires transitive jakarta.cdi;

    exports io.github.pickleflow.injection.cdi;
}
