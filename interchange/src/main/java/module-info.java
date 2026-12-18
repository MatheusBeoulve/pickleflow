/**
 * Language-neutral interchange formats between PickleFlow producers, runners and tools: published JSON schemas and
 * their codecs, with no dependency on any host language's model.
 */
module io.pickleflow.interchange {
    requires transitive org.jspecify;

    exports io.pickleflow.interchange.bindings;
    exports io.pickleflow.interchange.catalog;
    exports io.pickleflow.interchange.diagnostic;
    exports io.pickleflow.interchange.results;
    exports io.pickleflow.interchange.sarif;
}
