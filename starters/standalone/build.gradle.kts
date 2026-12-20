plugins {
    id("pickleflow.library-conventions")
}

description = "Standalone starter bundling JUnit 5 runner, Guice DI, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-standalone-core"))
    api(project(":pickleflow-runner-junit5"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
