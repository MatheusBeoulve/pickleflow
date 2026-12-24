plugins {
    id("pickleflow.library-conventions")
}

description = "Build-time contract of the PickleFlow indexer: its feature source extension point."

dependencies {
    api(project(":pickleflow-gherkin-model"))
}
