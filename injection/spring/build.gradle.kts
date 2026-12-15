plugins {
    id("pickleflow.library-conventions")
}

description = "Spring ApplicationContext implementation of PickleFlow's ObjectContainer and Lifetime contracts."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

dependencies {
    api(project(":pickleflow-injection-api"))
    api(libs.spring.context)
    api(libs.jakarta.inject.api)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
