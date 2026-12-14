import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.it"
description = "End-to-end compilation, execution, and cross-tooling fixture alignment tests (never published)."

dependencies {
    implementation(project(":pickleflow-glue-annotation-api"))
    implementation(project(":pickleflow-processor-api"))
    implementation(project(":pickleflow-platform-api"))
    implementation(project(":pickleflow-runtime"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-syntax"))
    implementation(project(":pickleflow-gherkin-jvm"))

    testImplementation(project(":pickleflow-processor"))
    testAnnotationProcessor(project(":pickleflow-processor"))
    testImplementation(project(":pickleflow-it-fixture-sources"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.named<JavaCompile>("compileTestJava").configure {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
