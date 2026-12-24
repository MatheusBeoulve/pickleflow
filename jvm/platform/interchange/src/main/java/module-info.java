/**
 * A JVM run's platform events as language-neutral interchange run events.
 */
module io.github.pickleflow.platform.interchange {
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.interchange;

    exports io.github.pickleflow.platform.interchange;
}
