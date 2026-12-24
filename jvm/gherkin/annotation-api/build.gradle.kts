plugins {
    id("pickleflow.library-conventions")
}

description = "The annotation JVM code declares Extended Gherkin tag types with: @Meta."

dependencies {
    api(project(":pickleflow-gherkin-model"))
}
