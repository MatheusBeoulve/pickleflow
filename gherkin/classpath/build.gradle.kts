plugins {
    id("pickleflow.library-conventions")
}

description = "The Gherkin dialects a class path carries as data (pickleflow/dialects/<code>/dialect.json), for any tool running on the JVM."

dependencies {
    api(project(":pickleflow-gherkin-model"))
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)
}
