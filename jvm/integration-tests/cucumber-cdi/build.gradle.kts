import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end verification of Cucumber glue on CDI, as cucumber-jakarta-cdi runs it: a CDI container " +
    "of its own for each scenario, running unchanged on PickleFlow."

dependencies {
    testImplementation(project(":pickleflow-starter-cdi-junit5"))
    testImplementation(project(":pickleflow-compat-cucumber-runtime"))
    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.weld.se.core)

    pickleflowIndexer(project(":pickleflow-compat-cucumber-runtime"))
}

// A bean archive is the class path entry holding META-INF/beans.xml: resources go beside the classes, as Maven puts them
sourceSets.test {
    output.setResourcesDir(java.classesDirectory)
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
    options.compilerArgs.add("-parameters")
}

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}
