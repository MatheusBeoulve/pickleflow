import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of pickleflow-starter-micronaut running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-micronaut"))
    testImplementation(project(":pickleflow-it-fixture-sources"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-indexer"))
    testAnnotationProcessor(libs.micronaut.inject.java)
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
}

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}
