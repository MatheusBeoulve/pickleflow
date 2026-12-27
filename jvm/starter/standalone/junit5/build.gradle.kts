plugins {
    id("pickleflow.library-conventions")
    id("pickleflow.index")
}

description = "Standalone starter bundling JUnit 5 runner, Guice DI, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-standalone"))
    api(project(":pickleflow-runner-junit5"))

    testImplementation(project(":pickleflow-platform-tck"))
    testImplementation(project(":pickleflow-platform-tree"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
