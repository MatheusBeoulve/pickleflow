/**
 * Build-time contract of the PickleFlow indexer: its {@link io.github.pickleflow.indexer.api.FeatureSource} extension
 * point, reading features from locations the indexer does not read itself.
 */
module io.github.pickleflow.indexer.api {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive org.jspecify;

    exports io.github.pickleflow.indexer.api;
}
