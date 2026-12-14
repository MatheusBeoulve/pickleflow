plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.gherkin"
description = "The Portuguese Gherkin dialect (# language: pt), as data: pickleflow/dialects/pt/dialect.json."

dependencies {
    testImplementation(project(":pickleflow-gherkin-jvm"))
    testImplementation(project(":pickleflow-gherkin"))
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.pickleflow.gherkin.dialect.pt")
    }
}

// Resource-only library: expose the JAR (containing dialect.json) rather than an empty classes directory on compileClasspath.
configurations.named("apiElements") {
    outgoing.variants.removeIf { it.name == "classes" }
}
