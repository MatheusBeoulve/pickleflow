plugins {
    id("pickleflow.library-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.gherkin"
description = "JVM-only Gherkin support: classpath dialects, reflection/classfile/element tag types, tag binding, and typed queries."

dependencies {
    api(project(":pickleflow-gherkin-api"))
    api(project(":pickleflow-annotation-api"))
    implementation(libs.classgraph)
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)
}
