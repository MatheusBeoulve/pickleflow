plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic CDI starter wiring a Jakarta CDI SE container for each scenario, SmallRye " +
    "Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-cdi"))
    api(project(":pickleflow-config-smallrye"))
    api(project(":pickleflow-reporting"))
    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
