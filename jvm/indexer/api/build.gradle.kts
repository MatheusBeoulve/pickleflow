plugins {
    id("pickleflow.library-conventions")
}

description = "Compile-time contract for building a PickleFlow processor: tag behavior annotations and processor extension points."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-gherkin-annotation-api"))
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))
}
