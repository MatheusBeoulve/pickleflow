plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.reporting"
description = "Reporting contracts and composable event-session utilities for PickleFlow."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-config-api"))
}
