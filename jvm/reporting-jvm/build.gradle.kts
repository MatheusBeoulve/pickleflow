plugins {
    id("pickleflow.library-conventions")
}

description = "A JVM run's events as language-neutral interchange events, for PickleFlow's reporters."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-config-api"))
    api(project(":pickleflow-reporting-api"))

    testImplementation(project(":pickleflow-reporting"))
    testImplementation(project(":pickleflow-reporting-console"))
    testImplementation(project(":pickleflow-reporting-junit-xml"))
    testImplementation(project(":pickleflow-reporting-results"))
    testImplementation(project(":pickleflow-reporting-teamcity"))
    testImplementation(project(":pickleflow-reporting-events"))
    testImplementation(project(":pickleflow-injection-api"))
    testImplementation(testFixtures(project(":pickleflow-injection-api")))
    testImplementation(libs.json.schema.validator)
}
