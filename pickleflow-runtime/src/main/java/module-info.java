/**
 * Runs execution trees: the default {@link io.pickleflow.platform.api.Engine} of the platform API.
 */
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;

    exports io.pickleflow.runtime;
}
