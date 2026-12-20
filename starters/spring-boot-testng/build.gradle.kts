plugins {
    id("pickleflow.library-conventions")
}

description = "Spring Boot TestNG starter wiring Spring Environment, Spring ApplicationContext scopes, TestNG runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-spring-boot-core"))
    api(project(":pickleflow-runner-testng"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
