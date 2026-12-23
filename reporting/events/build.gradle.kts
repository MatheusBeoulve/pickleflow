plugins {
    id("pickleflow.library-conventions")
}

description = "Reporter streaming a PickleFlow run's events as newline-delimited JSON, in the interchange format, for editors and tools."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-reporting"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
