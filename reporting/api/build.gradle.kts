plugins {
    id("pickleflow.library-conventions")
}

description = "Reporting SPI: reporters, and the sessions that write a run's report from its language-neutral events."

dependencies {
    api(project(":pickleflow-interchange"))
}
