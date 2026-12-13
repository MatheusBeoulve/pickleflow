/**
 * Reporting SPI contracts for PickleFlow runners.
 */
module io.pickleflow.reporting.api {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.config.api;

    exports io.pickleflow.reporting.api;
}
