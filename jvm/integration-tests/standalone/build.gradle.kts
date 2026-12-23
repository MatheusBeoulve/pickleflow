import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of pickleflow-starter-standalone-junit5 running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-bookstore-testkit-it"))
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(project(":pickleflow-reporting-teamcity"))
    testImplementation(project(":pickleflow-reporting-events"))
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
