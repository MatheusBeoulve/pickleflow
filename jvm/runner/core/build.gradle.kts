plugins {
    id("pickleflow.library-conventions")
}

description = "Shared runner bootstrap, SPIs, query filtering, and Launcher assembly for PickleFlow."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-platform-runtime"))
    api(project(":pickleflow-config-api"))
    api(project(":pickleflow-injection-api"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-interchange"))
    implementation(project(":pickleflow-reporting"))
    implementation(project(":pickleflow-platform-interchange"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
    testImplementation(project(":pickleflow-config-tck"))
}
