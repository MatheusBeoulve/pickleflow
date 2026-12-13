import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
}

group = "io.pickleflow.it"
description = "End-to-end verification of pickleflow-starter-standalone running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-standalone"))
    testAnnotationProcessor(project(":pickleflow-processor"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
