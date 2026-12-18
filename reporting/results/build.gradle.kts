plugins {
    id("pickleflow.library-conventions")
}

description = "Reporter writing a PickleFlow run's results as newline-delimited JSON, in the interchange format."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-interchange"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(libs.json.schema.validator)
}
