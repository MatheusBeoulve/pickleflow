plugins {
    id("pickleflow.library-conventions")
}

description = "The annotations users put in their code to write PickleFlow glue and give their tags behavior."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-annotation-api"))
    api(project(":pickleflow-gherkin-annotation-api"))
    api(project(":pickleflow-platform-api"))
}
