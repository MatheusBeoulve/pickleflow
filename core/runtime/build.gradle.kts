plugins {
    id("pickleflow.library-conventions")
}

description = "Runs execution trees: the default engine of the platform API and its resolvers."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-gherkin-api"))
    implementation(project(":pickleflow-config-api"))
    implementation(project(":pickleflow-gherkin"))
    api(project(":pickleflow-gherkin-jvm"))

    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}
