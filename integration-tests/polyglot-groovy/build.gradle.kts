import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    groovy
    id("pickleflow.index")
}

description = "Polyglot Jandex+ASM indexer integration tests for Groovy (no annotationProcessor, no kapt)."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    testImplementation(libs.groovy)
    testImplementation(project(":pickleflow-starter-standalone"))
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
