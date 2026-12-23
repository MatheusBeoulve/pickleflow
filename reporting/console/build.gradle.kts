plugins {
    id("pickleflow.library-conventions")
}

description = "Console summary reporter for PickleFlow runs."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-reporting"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
