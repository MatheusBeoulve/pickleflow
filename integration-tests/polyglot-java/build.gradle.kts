import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "Polyglot Jandex+ASM indexer integration tests for Java (no annotationProcessor, no kapt)."

pickleflowIndex {
    indexMain.set(true)
    verifyJunitXmlReport.set(true)
}

dependencies {
    implementation(project(":pickleflow-glue-annotation-api"))
    implementation(project(":pickleflow-platform-api"))
    implementation(project(":pickleflow-indexer-api"))

    testImplementation(project(":pickleflow-starter-standalone"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.add("-parameters")
}

tasks.named<JavaCompile>("compileTestJava") {
    options.compilerArgs.add("-parameters")
    options.errorprone.enabled.set(false)
}
