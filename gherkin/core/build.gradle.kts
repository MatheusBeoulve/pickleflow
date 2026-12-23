plugins {
    id("pickleflow.library-conventions")
}

description = "Extended Gherkin implementation: model parser, writer, outline expansion, DocString validation, and surgical edits."

dependencies {
    api(project(":pickleflow-gherkin-api"))
    api(project(":pickleflow-gherkin-syntax"))

    testImplementation(testFixtures(project(":pickleflow-gherkin-model")))
}
