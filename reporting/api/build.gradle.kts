plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.reporting"
description = "Reporting SPI, composable event-session utilities, and runner bridge for PickleFlow."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-config-api"))
    api(project(":pickleflow-runner-core"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
