plugins {
    id("pickleflow.library-conventions")
}

description = "Extended Gherkin for glue written on the JVM: @Meta tag types read from reflection, class files and compiler elements, tag binding, and typed queries."

dependencies {
    api(project(":pickleflow-gherkin-api"))
    api(project(":pickleflow-annotation-api"))
    api(project(":pickleflow-gherkin-annotation-api"))
    implementation(libs.classgraph)
}
