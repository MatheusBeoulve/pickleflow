/**
 * Minimal composable {@link io.pickleflow.platform.api.Suite} / {@link io.pickleflow.platform.api.Node} /
 * {@link io.pickleflow.platform.api.Invocation} and separated event pub/sub contracts.
 */
module io.pickleflow.platform.api {
    requires transitive io.pickleflow.config.api;
    requires transitive io.pickleflow.expression.api;
    requires transitive io.pickleflow.injection.api;
    requires transitive org.jspecify;

    exports io.pickleflow.platform.api;
}
