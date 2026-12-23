/**
 * The one implementation of PickleFlow's JVM glue rules: {@link io.github.pickleflow.glue.rules.GlueReader} reads glue over
 * any {@link io.github.pickleflow.glue.model.api.GlueBackend}, so the indexer and the editors find, bind, reach and reject
 * glue alike.
 */
module io.github.pickleflow.glue.rules {
    requires transitive io.github.pickleflow.glue.model.api;

    exports io.github.pickleflow.glue.rules;
}
