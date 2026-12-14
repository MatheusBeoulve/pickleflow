plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.starter"
description = "Standalone starter bundling JUnit Platform runner, Guice DI, SpEL expressions, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-processor-api"))
    api(project(":pickleflow-runtime"))
    api(project(":pickleflow-runner-junit-platform"))
    api(project(":pickleflow-injection-guice"))
    api(project(":pickleflow-expression-spel"))
    api(project(":pickleflow-config-smallrye"))
    api(project(":pickleflow-reporting-console"))
    api(project(":pickleflow-reporting-junit-xml"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
