plugins {
    id("pickleflow.library-conventions")
}

description = "Micronaut PropertyResolver/Environment implementation of PickleFlow's Configuration contract."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-config-api"))
    api(libs.micronaut.core)
    testImplementation(project(":pickleflow-config-tck"))
    testImplementation(libs.micronaut.inject)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
