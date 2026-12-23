plugins {
    id("pickleflow.library-conventions")
}

description = "What PickleFlow's reporters share: a run's tree and snapshot from its events, and which reporters a run writes."

dependencies {
    api(project(":pickleflow-reporting-api"))

    testImplementation(testFixtures(project(":pickleflow-interchange")))
}
