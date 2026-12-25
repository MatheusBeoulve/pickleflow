import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
    id("pickleflow.index")
}

description = "Spring Boot Test integration (TestContextManager, @SpringBootTest, @WebMvcTest, @DataJpaTest, @DirtiesContext) for PickleFlow scopes."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-spring-boot"))
    api(libs.spring.test)
    api(libs.spring.boot.test)

    testImplementation(project(":pickleflow-runner-junit5"))
    testImplementation(libs.jakarta.annotation.api)
    testImplementation(project(":pickleflow-platform-tck"))
    testImplementation(project(":pickleflow-platform-tree"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.test {
    modularity.inferModulePath.set(false)
}
