plugins {
    id("pickleflow.library-conventions")
}

description = "Spring Environment implementation of PickleFlow's Configuration contract."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-config-api"))
    api(libs.spring.core)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
