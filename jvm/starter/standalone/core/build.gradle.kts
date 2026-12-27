plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner-agnostic standalone starter wiring Guice DI, SmallRye Config, and reporters, with @GuiceScenarios for scenarios run with injectors of their own."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-runner"))
    api(project(":pickleflow-injection-guice"))
    api(project(":pickleflow-config-smallrye"))
    api(project(":pickleflow-reporting"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
