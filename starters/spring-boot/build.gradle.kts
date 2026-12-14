plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.starter"
description = "Spring Boot starter wiring Spring Environment, Spring ApplicationContext scopes, SpEL bean resolution, JUnit Platform runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-processor-api"))
    api(project(":pickleflow-runtime"))
    api(project(":pickleflow-runner-junit-platform"))
    api(project(":pickleflow-injection-spring"))
    api(project(":pickleflow-expression-spel"))
    api(project(":pickleflow-config-spring"))
    api(project(":pickleflow-reporting-console"))
    api(project(":pickleflow-reporting-junit-xml"))
    api(libs.spring.boot)
    api(libs.spring.boot.autoconfigure)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
