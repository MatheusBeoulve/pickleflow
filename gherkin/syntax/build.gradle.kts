plugins {
    id("pickleflow.library-conventions")
}

description = "Lossless Extended Gherkin syntax trees, incremental-safe lexer/parser, editor analysis, completions, hovers, and quick fixes."

dependencies {
    api(project(":pickleflow-gherkin-api"))
    api(project(":pickleflow-interchange"))

    testImplementation(project(":pickleflow-gherkin-jvm"))
}
