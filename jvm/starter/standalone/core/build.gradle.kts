plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic standalone starter wiring Guice DI, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-indexer-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-guice"))
    api(project(":pickleflow-config-smallrye"))
    api(project(":pickleflow-reporting-console"))
    api(project(":pickleflow-reporting-junit-xml"))
    api(project(":pickleflow-reporting-results"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
