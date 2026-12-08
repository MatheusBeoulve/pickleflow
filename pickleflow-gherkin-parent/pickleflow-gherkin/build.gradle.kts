plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.gherkin"
description = "Extended Gherkin implementation: model parser, writer, outline expansion, interpolation, DocString validation, and surgical edits."

dependencies {
    api(project(":pickleflow-gherkin-api"))
    api(project(":pickleflow-gherkin-syntax"))

    testImplementation(project(":pickleflow-gherkin-jvm"))
}
