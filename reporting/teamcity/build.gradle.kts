plugins {
    id("pickleflow.library-conventions")
}

description = "TeamCity service-message reporter for IntelliJ IDEA and TeamCity CI."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-reporting"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(testFixtures(project(":pickleflow-interchange")))
}
