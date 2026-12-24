plugins {
    id("pickleflow.library-conventions")
}

description = "Language-neutral conformance kit: cases every PickleFlow host must run alike, and the checker of a run's events."

dependencies {
    api(project(":pickleflow-interchange"))

    testImplementation(testFixtures(project(":pickleflow-interchange")))
    testImplementation(libs.jakarta.json.api)
    testRuntimeOnly(libs.parsson)
}

// The cases ship in the jar too, for JVM hosts to read from the class path.
tasks.named<ProcessResources>("processResources") {
    from("cases") {
        into("pickleflow/conformance/cases")
    }
}
