plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.reporting"
description = "Console summary reporter for PickleFlow runs."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
