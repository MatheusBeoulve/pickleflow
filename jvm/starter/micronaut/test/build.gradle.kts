import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
    id("pickleflow.index")
}

description = "Micronaut Test integration (@MicronautTest, @MockBean, @Property, test transactions) for PickleFlow scopes."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-micronaut"))
    api(libs.micronaut.context)
    api(libs.micronaut.test.junit5)

    testImplementation(project(":pickleflow-runner-junit5"))
    testImplementation(libs.micronaut.data.tx.jdbc)
    testImplementation(libs.h2)
    testAnnotationProcessor(libs.micronaut.inject.java)
    testImplementation(project(":pickleflow-platform-tck"))
    testImplementation(project(":pickleflow-platform-tree"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.test {
    modularity.inferModulePath.set(false)
}
