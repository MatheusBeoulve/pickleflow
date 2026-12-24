plugins {
    id("pickleflow.library-conventions")
}

description = "PickleFlow's reporters, written from a run's interchange events: console, JUnit XML, results, TeamCity and events, and what they share."

pickleflow {
    javacLint.set("all,-processing,-exports")
}

dependencies {
    api(project(":pickleflow-reporting-api"))

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(testFixtures(project(":pickleflow-interchange")))
    testImplementation(libs.json.schema.validator)
}
