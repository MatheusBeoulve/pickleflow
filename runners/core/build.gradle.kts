plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.runner"
description = "Shared runner bootstrap, SPIs, query filtering, and Launcher assembly for PickleFlow."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-runtime"))
    api(project(":pickleflow-config-api"))
    api(project(":pickleflow-expression-api"))
    api(project(":pickleflow-injection-api"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-reporting-api"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
