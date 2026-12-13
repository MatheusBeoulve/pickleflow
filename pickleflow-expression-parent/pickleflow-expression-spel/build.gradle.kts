plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.expression"
description = "Spring Expression Language (SpEL) implementation of PickleFlow's ExpressionEngine."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-expression-api"))
    implementation(libs.spring.expression)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
