/**
 * The contract a dependency-injection framework implements to provide PickleFlow's objects:
 * {@link io.pickleflow.injection.api.ObjectContainer} and {@link io.pickleflow.injection.api.Lifetime}.
 */
module io.pickleflow.injection.api {
    requires transitive org.jspecify;

    exports io.pickleflow.injection.api;
}
