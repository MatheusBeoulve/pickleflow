plugins {
    id("pickleflow.library-conventions")
}

description = "Build-time contract of the PickleFlow indexer: tag behavior annotations and its feature source extension point."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-gherkin-annotation-api"))
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))
}
