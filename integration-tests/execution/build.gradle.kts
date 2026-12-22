import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "End-to-end compilation, execution, and cross-tooling fixture alignment tests (never published)."

dependencies {
    implementation(project(":pickleflow-glue-annotation-api"))
    implementation(project(":pickleflow-indexer-api"))
    implementation(project(":pickleflow-platform-api"))
    implementation(project(":pickleflow-runtime"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-syntax"))
    implementation(project(":pickleflow-gherkin-jvm"))

    testImplementation(project(":pickleflow-indexer"))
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

pickleflowIndex {
    featureDir.set(layout.projectDirectory.dir("src/test/resources"))
}
