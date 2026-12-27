import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

val mockitoAgent = configurations.create("mockitoAgent")

description = "End-to-end verification of pickleflow-starter-micronaut-junit5 running .feature files directly via JUnit " +
        "Platform, and of what step classes other than the @MicronautScenarios class can use of the framework (never published)."

dependencies {
    testImplementation(project(":pickleflow-starter-micronaut-junit5"))
    testImplementation(project(":pickleflow-starter-micronaut-test"))
    testImplementation(project(":pickleflow-fixtures-it"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-indexer"))
    testAnnotationProcessor(libs.micronaut.inject.java)
    testImplementation(libs.micronaut.data.tx.jdbc)
    testImplementation(libs.h2)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jakarta.annotation.api)
    mockitoAgent(libs.mockito.core) { isTransitive = false }
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-javaagent:${mockitoAgent.singleFile}", "-Xshare:off") })
}

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}
