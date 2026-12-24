plugins {
    id("pickleflow.library-conventions")
}

description = "The Spanish Gherkin dialect (# language: es), as data: pickleflow/dialects/es/dialect.json."

dependencies {
    testImplementation(project(":pickleflow-gherkin-dialect-classpath"))
    testImplementation(project(":pickleflow-gherkin"))
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "io.github.pickleflow.gherkin.dialect.es")
    }
}

// Resource-only library: expose the JAR (containing dialect.json) rather than an empty classes directory on compileClasspath.
configurations.named("apiElements") {
    outgoing.variants.removeIf { it.name == "classes" }
}
