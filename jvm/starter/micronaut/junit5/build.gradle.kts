import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
    id("pickleflow.index")
}

description = "Micronaut starter: the run's glue from a plain Micronaut context, the JUnit 5 runner, and reporters."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-micronaut"))
    api(project(":pickleflow-runner-junit5"))

    testAnnotationProcessor(libs.micronaut.inject.java)
    testImplementation(project(":pickleflow-platform-tck"))
    testImplementation(project(":pickleflow-platform-tree"))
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
