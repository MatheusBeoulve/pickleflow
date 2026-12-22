plugins {
    id("pickleflow.library-conventions")
}

description = "Polyglot JVM bytecode indexer and generator using Jandex and ASM: works across Java, Kotlin, Groovy, and Scala without annotation processing."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))
    api(project(":pickleflow-indexer-api"))

    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-jvm"))
    implementation(project(":pickleflow-runtime"))
    implementation(project(":pickleflow-injection-api"))
    implementation(libs.jandex)
    implementation(libs.asm)

    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(libs.jakarta.json.api)
    testImplementation(libs.json.schema.validator)
    testRuntimeOnly(libs.parsson)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
