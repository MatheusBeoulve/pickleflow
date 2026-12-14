plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow"
description = "The execution tree of Extended Gherkin specifications and the contract of the engine that runs it."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-injection-api"))
}
