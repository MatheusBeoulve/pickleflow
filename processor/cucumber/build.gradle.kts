plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow"
description = "Cucumber-java compatibility glue source and runtime adapters for the PickleFlow annotation processor."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    implementation(project(":pickleflow-processor-api"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(project(":pickleflow-platform-api"))

    compileOnly(platform(libs.cucumber.bom))
    compileOnly(libs.cucumber.java)
    compileOnly(libs.apiguardian.api)
    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(project(":pickleflow-processor"))
    testImplementation(project(":pickleflow-runtime"))
    testImplementation(project(":pickleflow-gherkin"))
    testImplementation(project(":pickleflow-gherkin-jvm"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-expression-api"))
    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-injection-api"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
