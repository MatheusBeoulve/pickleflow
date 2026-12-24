plugins {
    id("pickleflow.library-conventions")
}

description = "A JVM run's platform events as language-neutral interchange run events."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))

    testImplementation(project(":pickleflow-reporting-api"))
    testImplementation(project(":pickleflow-reporting"))
    testImplementation(project(":pickleflow-reporting-console"))
    testImplementation(project(":pickleflow-reporting-junit-xml"))
    testImplementation(project(":pickleflow-reporting-results"))
    testImplementation(project(":pickleflow-reporting-teamcity"))
    testImplementation(project(":pickleflow-reporting-events"))
    testImplementation(project(":pickleflow-config-api"))
    testImplementation(project(":pickleflow-injection-api"))
    testImplementation(testFixtures(project(":pickleflow-injection-api")))
    testImplementation(libs.json.schema.validator)
}
