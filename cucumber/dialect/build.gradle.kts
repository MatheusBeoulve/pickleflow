plugins {
    id("pickleflow.library-conventions")
}

description = "The Cucumber glue dialect: reads io.cucumber.java step definitions, hooks and converters as PickleFlow " +
    "glue over any glue backend, for the indexer and the editors alike."

dependencies {
    api(project(":pickleflow-glue-model-api"))
}
