plugins {
    id("pickleflow.library-conventions")
}

description = "Standalone TestNG starter bundling TestNG runner, Guice DI, SmallRye Config, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-standalone-core"))
    api(project(":pickleflow-runner-testng"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
