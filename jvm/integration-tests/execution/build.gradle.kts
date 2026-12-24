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
    implementation(project(":pickleflow-platform-runtime"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-syntax"))
    implementation(project(":pickleflow-gherkin-tags"))
    implementation(project(":pickleflow-gherkin-dialect-classpath"))

    testImplementation(project(":pickleflow-indexer"))
    testImplementation(project(":pickleflow-fixtures-it"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.named<JavaCompile>("compileTestJava").configure {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
}

