import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of pickleflow-starter-spring-boot-junit5 running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-spring-boot-junit5"))
    testImplementation(project(":pickleflow-starter-spring-boot-test"))
    testImplementation(project(":pickleflow-fixtures-it"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-indexer"))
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
