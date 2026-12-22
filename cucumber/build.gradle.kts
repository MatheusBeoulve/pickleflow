plugins {
    id("pickleflow.library-conventions")
}

description = "Cucumber-java compatibility BytecodeGlueSource SPI and runtime adapters for the PickleFlow Jandex+ASM indexer."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    implementation(project(":pickleflow-indexer-api"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(project(":pickleflow-platform-api"))

    compileOnly(project(":pickleflow-indexer"))
    compileOnly(libs.jandex)
    compileOnly(platform(libs.cucumber.bom))
    compileOnly(libs.cucumber.java)
    compileOnly(libs.apiguardian.api)
    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(project(":pickleflow-indexer"))
    testImplementation(libs.jandex)
    testImplementation(project(":pickleflow-runtime"))
    testImplementation(project(":pickleflow-gherkin"))
    testImplementation(project(":pickleflow-gherkin-jvm"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-injection-api"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
