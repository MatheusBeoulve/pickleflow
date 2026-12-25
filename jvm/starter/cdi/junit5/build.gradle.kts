plugins {
    id("pickleflow.library-conventions")
}

description = "CDI starter bundling a Jakarta CDI SE container for each scenario, SmallRye Config, the JUnit 5 " +
    "runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-cdi"))
    api(project(":pickleflow-runner-junit5"))

    testImplementation(libs.weld.se.core)
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
