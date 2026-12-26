plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic Micronaut starter: the run's glue from a plain Micronaut context, and reporters; scenarios get their application contexts from @MicronautScenarios classes or configurers."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-micronaut"))
    api(project(":pickleflow-config-micronaut"))
    api(project(":pickleflow-reporting"))
    api(libs.micronaut.inject)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
