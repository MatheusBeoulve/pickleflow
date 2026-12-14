plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.expression"
description = "Spring Expression Language (SpEL) implementation of PickleFlow's ExpressionEngine."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-expression-api"))
    api(libs.spring.expression)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
