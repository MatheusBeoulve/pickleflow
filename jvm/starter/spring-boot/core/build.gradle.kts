plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic Spring Boot starter: the run's glue from a plain Spring context, and reporters; scenarios get their application contexts from @SpringScenarios classes."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-spring"))
    api(project(":pickleflow-config-spring"))
    api(project(":pickleflow-reporting"))
    api(libs.spring.boot)
    api(libs.spring.boot.autoconfigure)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
