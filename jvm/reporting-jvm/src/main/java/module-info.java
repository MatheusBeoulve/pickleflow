/**
 * A JVM run's events as language-neutral interchange events, for PickleFlow's reporters.
 */
module io.github.pickleflow.reporting.jvm {
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.config.api;
    requires transitive io.github.pickleflow.reporting.api;

    exports io.github.pickleflow.reporting.jvm;
}
