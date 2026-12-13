plugins {
    id("pickleflow.library-conventions")
}

group = "io.pickleflow.reporting"
description = "Reporting SPI for PickleFlow runners."

dependencies {
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-config-api"))
}
