plugins {
    id("pickleflow.library-conventions")
}

description = "Extended Gherkin runtime and editor facade contracts."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-expression-api"))
}
