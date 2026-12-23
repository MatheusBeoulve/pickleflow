/**
 * The one implementation of PickleFlow's JVM glue rules: {@link io.pickleflow.glue.rules.GlueReader} reads glue over
 * any {@link io.pickleflow.glue.model.api.GlueBackend}, so the indexer and the editors find, bind, reach and reject
 * glue alike.
 */
module io.pickleflow.glue.rules {
    requires transitive io.pickleflow.glue.model.api;

    exports io.pickleflow.glue.rules;
}
