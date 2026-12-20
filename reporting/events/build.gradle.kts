plugins {
    id("pickleflow.library-conventions")
}

description = "Streaming NDJSON event reporter for VS Code, editors, and external tools."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-interchange"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)
}
