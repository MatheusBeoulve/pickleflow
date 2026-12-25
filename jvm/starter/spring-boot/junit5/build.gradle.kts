plugins {
    id("pickleflow.library-conventions")
}

description = "Spring Boot starter wiring Spring Environment, Spring ApplicationContext scopes, JUnit 5 runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-spring-boot"))
    api(project(":pickleflow-runner-junit5"))
    testImplementation(project(":pickleflow-config-tck"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
