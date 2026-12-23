plugins {
    id("pickleflow.library-conventions")
}

description = "Builds the execution tree of Extended Gherkin features bound to their glue: shared by the runtime, which " +
    "runs it, and the indexer, which checks features with it at build time."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-gherkin-syntax"))
    api(project(":pickleflow-glue-model-api"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-glue-rules"))

    testImplementation(testFixtures(project(":pickleflow-injection-api")))
    // the engine runs the trees the lifetime tests build
    testImplementation(project(":pickleflow-platform-runtime"))
}
