plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.runner"
description = "Shared runner bootstrap, SPIs, query filtering, and Launcher assembly for PickleFlow."

dependencies {
    api(project(":pickleflow-runtime"))
    api(project(":pickleflow-config-api"))
    api(project(":pickleflow-expression-api"))
    api(project(":pickleflow-injection-api"))
    api(project(":pickleflow-reporting-api"))
    implementation(project(":pickleflow-gherkin"))
}
