plugins {
    id("pickleflow.library-conventions")
}

description = "The annotations users put in their code to write PickleFlow glue."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-annotation-api"))
    api(project(":pickleflow-gherkin-annotation-api"))
}
