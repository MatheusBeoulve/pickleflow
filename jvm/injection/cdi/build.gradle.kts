plugins {
    id("pickleflow.library-conventions")
}

description = "Jakarta CDI SE implementation of PickleFlow's ObjectContainer and Lifetime contracts: a CDI container " +
    "for each lifetime that looks objects up, a scenario's own."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-injection-api"))
    api(libs.jakarta.cdi.api)

    testImplementation(libs.weld.se.core)
    testImplementation(libs.jakarta.annotation.api)

    testImplementation(project(":pickleflow-injection-tck"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
