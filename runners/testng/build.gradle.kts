plugins {
    id("pickleflow.library-conventions")
}

description = "TestNG runner executing PickleFlow ExecutableSpecifications with PickleFlow-managed parallelism."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-runner-core"))
    api(libs.testng)
}

tasks.test {
    modularity.inferModulePath.set(false)
}
