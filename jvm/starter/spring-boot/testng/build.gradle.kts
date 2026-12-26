plugins {
    id("pickleflow.library-conventions")
}

description = "Spring Boot TestNG starter: the run's glue from a plain Spring context, the TestNG runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-spring-boot"))
    api(project(":pickleflow-runner-testng"))
    testImplementation(project(":pickleflow-starter-spring-boot-test"))
    testImplementation(project(":pickleflow-platform-tree"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
