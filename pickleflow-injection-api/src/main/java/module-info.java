/**
 * Minimal dependency-injection contracts: {@link io.pickleflow.injection.api.ObjectFactory} and
 * {@link io.pickleflow.injection.api.InjectionException}.
 */
module io.pickleflow.injection.api {
    requires transitive org.jspecify;

    exports io.pickleflow.injection.api;
}
