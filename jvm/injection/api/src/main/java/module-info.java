/**
 * The contract a dependency-injection framework implements to provide PickleFlow's objects:
 * {@link io.github.pickleflow.injection.api.ObjectContainer} and {@link io.github.pickleflow.injection.api.Lifetime}.
 */
module io.github.pickleflow.injection.api {
    requires transitive org.jspecify;

    exports io.github.pickleflow.injection.api;
}
