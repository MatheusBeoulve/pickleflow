plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.gherkin"
description = "Lossless Extended Gherkin syntax trees, incremental-safe lexer/parser, editor analysis, completions, hovers, and quick fixes."

dependencies {
    api(project(":pickleflow-gherkin-api"))

    testImplementation(project(":pickleflow-gherkin-jvm"))
}
