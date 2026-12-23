/**
 * Language-neutral interchange formats between PickleFlow producers, runners and tools: published JSON schemas and
 * their codecs, with no dependency on any host language's model.
 */
module io.github.pickleflow.interchange {
    requires transitive org.jspecify;

    exports io.github.pickleflow.interchange.bindings;
    exports io.github.pickleflow.interchange.catalog;
    exports io.github.pickleflow.interchange.diagnostic;
    exports io.github.pickleflow.interchange.events;
    exports io.github.pickleflow.interchange.results;
    exports io.github.pickleflow.interchange.sarif;
}
