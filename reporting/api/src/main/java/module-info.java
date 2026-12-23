/**
 * Reporting SPI: reporters, and the sessions that write a run's report from its language-neutral events.
 */
module io.github.pickleflow.reporting.api {
    requires transitive io.github.pickleflow.interchange;

    exports io.github.pickleflow.reporting.api;
}
