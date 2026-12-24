plugins {
    id("pickleflow.library-conventions")
}

description = "Runs execution trees: the launcher and the default engine of the platform API."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-gherkin-api"))
    implementation(project(":pickleflow-gherkin"))
    api(project(":pickleflow-gherkin-tags"))
    implementation(project(":pickleflow-gherkin-dialect-classpath"))
    implementation(project(":pickleflow-glue-model-api"))
    implementation(project(":pickleflow-glue-rules"))
    implementation(project(":pickleflow-platform-tree"))

    testImplementation(testFixtures(project(":pickleflow-injection-api")))

    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}
