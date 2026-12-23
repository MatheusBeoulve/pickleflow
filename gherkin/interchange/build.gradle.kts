plugins {
    id("pickleflow.library-conventions")
}

description = "Gherkin's diagnostics in the language-neutral interchange format: the bridge between the Gherkin toolkit " +
    "and the interchange formats."

dependencies {
    api(project(":pickleflow-gherkin-syntax"))
    api(project(":pickleflow-interchange"))
}
