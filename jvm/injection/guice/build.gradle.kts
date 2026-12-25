plugins {
    id("pickleflow.library-conventions")
}

description = "Guice 7 implementation of PickleFlow's ObjectContainer and Lifetime contracts."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-injection-api"))
    api(libs.guice)
    api(libs.jakarta.inject.api)

    testImplementation(project(":pickleflow-injection-tck"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
