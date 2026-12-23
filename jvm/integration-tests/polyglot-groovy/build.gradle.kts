import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    groovy
    id("pickleflow.index")
}

description = "Groovy glue for the bookstore's wishlists, on top of the bookstore testkit: indexed from bytecode."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    testImplementation(libs.groovy)
    testImplementation(project(":pickleflow-bookstore-testkit-it"))
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.named<GroovyCompile>("compileTestGroovy") {
    groovyOptions.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}
