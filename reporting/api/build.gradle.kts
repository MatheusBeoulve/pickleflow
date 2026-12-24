plugins {
    id("pickleflow.library-conventions")
}

description = "What a report is: a listener of a run's language-neutral events."

dependencies {
    api(project(":pickleflow-interchange"))
}
