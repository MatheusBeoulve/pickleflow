import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
}

description = "Micronaut starter wiring Micronaut Environment, ApplicationContext scopes, JUnit 5 runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-micronaut-core"))
    api(project(":pickleflow-runner-junit5"))

    testImplementation(project(":pickleflow-processor"))
    testAnnotationProcessor(project(":pickleflow-processor"))
    testAnnotationProcessor(libs.micronaut.inject.java)
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.test {
    modularity.inferModulePath.set(false)
}

tasks.javadoc {
    enabled = false
}
