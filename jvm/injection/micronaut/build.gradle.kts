plugins {
    id("pickleflow.library-conventions")
}

description = "Micronaut ApplicationContext implementation of PickleFlow's ObjectContainer and Lifetime contracts."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-injection-api"))
    api(libs.micronaut.inject)
    api(libs.jakarta.inject.api)

    annotationProcessor(libs.micronaut.inject.java)
    testAnnotationProcessor(libs.micronaut.inject.java)

    testImplementation(project(":pickleflow-injection-tck"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
