plugins {
    id("pickleflow.library-conventions")
}

description = "Standalone TestNG starter bundling TestNG runner, Guice DI, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-processor-api"))
    api(project(":pickleflow-runtime"))
    api(project(":pickleflow-runner-testng"))
    api(project(":pickleflow-injection-guice"))
    api(project(":pickleflow-config-smallrye"))
    api(project(":pickleflow-reporting-console"))
    api(project(":pickleflow-reporting-junit-xml"))
    api(project(":pickleflow-reporting-results"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
