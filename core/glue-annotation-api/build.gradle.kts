plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow"
description = "The annotations users put in their code to write PickleFlow glue."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-annotation-api"))
}
