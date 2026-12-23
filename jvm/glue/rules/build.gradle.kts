plugins {
    id("pickleflow.library-conventions")
}

description = "The one implementation of PickleFlow's JVM glue rules, over any glue backend: what is glue, how it " +
    "binds, what it reaches and what is wrong with it, the same for the indexer and the editors."

dependencies {
    api(project(":pickleflow-glue-model-api"))
}
