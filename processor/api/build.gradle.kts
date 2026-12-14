plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow"
description = "Compile-time contract for building a PickleFlow processor: tag behavior annotations and processor extension points."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-platform-api"))
}
