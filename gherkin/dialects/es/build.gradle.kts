plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.gherkin"
description = "The Spanish Gherkin dialect (# language: es), as data: pickleflow/dialects/es/dialect.json."

dependencies {
    testImplementation(project(":pickleflow-gherkin-jvm"))
    testImplementation(project(":pickleflow-gherkin"))
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.pickleflow.gherkin.dialect.es")
    }
}

// Resource-only library: expose the JAR (containing dialect.json) rather than an empty classes directory on compileClasspath.
configurations.named("apiElements") {
    outgoing.variants.removeIf { it.name == "classes" }
}
