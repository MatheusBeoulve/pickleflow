plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.runner"
description = "JUnit Platform TestEngine running PickleFlow ExecutableSpecifications."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(platform(libs.junit.bom))
    api(project(":pickleflow-runner-core"))
    api(libs.junit.platform.engine)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(libs.junit.platform.testkit)
}
