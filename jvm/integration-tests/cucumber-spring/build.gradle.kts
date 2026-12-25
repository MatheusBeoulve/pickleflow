import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of cucumber-spring glue, a @CucumberContextConfiguration class configuring " +
    "every scenario, running unchanged on PickleFlow."

dependencies {
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(project(":pickleflow-starter-spring-boot-test"))
    testImplementation(project(":pickleflow-compat-cucumber-runtime"))
    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.cucumber.spring)

    pickleflowIndexer(project(":pickleflow-compat-cucumber-runtime"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
    options.compilerArgs.add("-parameters")
}

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}
