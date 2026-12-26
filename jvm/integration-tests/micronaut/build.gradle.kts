import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of pickleflow-starter-micronaut-junit5 running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-micronaut-junit5"))
    testImplementation(project(":pickleflow-starter-micronaut-test"))
    testImplementation(project(":pickleflow-fixtures-it"))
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
