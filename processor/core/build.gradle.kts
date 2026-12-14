plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow"
description = "Generates the ExecutableSpecification of a compilation and checks its features at compile time."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic")
}

dependencies {
    implementation(project(":pickleflow-processor-api"))
    implementation(project(":pickleflow-glue-annotation-api"))
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-jvm"))
    implementation(project(":pickleflow-runtime"))
    implementation(libs.javapoet)

    compileOnly(libs.avaje.spi.service)
    annotationProcessor(libs.avaje.spi.service)

    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
