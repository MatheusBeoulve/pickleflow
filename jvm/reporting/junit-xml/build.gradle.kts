plugins {
    id("pickleflow.library-conventions")
}

description = "JUnit XML reporter for PickleFlow runs."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
