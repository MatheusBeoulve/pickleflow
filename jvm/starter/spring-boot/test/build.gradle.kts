import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
    id("pickleflow.index")
}

description = "Spring Boot Test integration (TestContextManager, @SpringBootTest, @WebMvcTest, @DataJpaTest, @DirtiesContext) for PickleFlow scopes."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

// Mockito as a Java agent, as it asks on JDK 21 instead of attaching itself
val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    api(project(":pickleflow-starter-spring-boot"))
    api(libs.spring.test)
    api(libs.spring.boot.test)

    testImplementation(project(":pickleflow-runner-junit5"))
    testImplementation(libs.jakarta.annotation.api)
    testImplementation(project(":pickleflow-platform-tck"))
    testImplementation(project(":pickleflow-platform-tree"))
    testImplementation(libs.mockito.core)
    mockitoAgent(libs.mockito.core) { isTransitive = false }
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.test {
    modularity.inferModulePath.set(false)
    // the agent appends to the boot class path, which class-data sharing does not support
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-javaagent:${mockitoAgent.singleFile}", "-Xshare:off") })
}
