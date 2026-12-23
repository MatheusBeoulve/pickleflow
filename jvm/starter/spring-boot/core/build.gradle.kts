plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic Spring Boot starter wiring Spring Environment, ApplicationContext scopes, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-indexer-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-spring"))
    api(project(":pickleflow-config-spring"))
    api(project(":pickleflow-reporting-console"))
    api(project(":pickleflow-reporting-junit-xml"))
    api(project(":pickleflow-reporting-results"))
    api(libs.spring.boot)
    api(libs.spring.boot.autoconfigure)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
