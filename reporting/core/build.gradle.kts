plugins {
    id("pickleflow.library-conventions")
}

description = "PickleFlow's reports, each a listener of a run's interchange events: console, JUnit XML, Cucumber JSON, results, events and TeamCity."

dependencies {
    api(project(":pickleflow-reporting-api"))

    testImplementation(testFixtures(project(":pickleflow-interchange")))
    testImplementation(libs.json.schema.validator)
}
