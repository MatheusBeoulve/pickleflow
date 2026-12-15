plugins {
    id("pickleflow.library-conventions")
}

description = "Reporting contracts and composable event-session utilities for PickleFlow."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-config-api"))
}
