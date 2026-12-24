plugins {
    id("pickleflow.library-conventions")
}

description = "The execution tree of Extended Gherkin specifications, the contract of the engine that runs it, and what tags do to it."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-injection-api"))

    testImplementation(project(":pickleflow-gherkin-annotation-api"))
}
