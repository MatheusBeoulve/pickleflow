plugins {
    id("pickleflow.library-conventions")
}

description = "The contract every reader of JVM glue binds to: the glue model, the backend a host reads code through, " +
    "the glue dialect SPI and the problem codes."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-annotation-api"))
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))
}
