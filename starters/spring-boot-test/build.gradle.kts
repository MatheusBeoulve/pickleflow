import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
}

description = "Spring Boot Test integration (TestContextManager, @SpringBootTest, @WebMvcTest, @DataJpaTest, @DirtiesContext) for PickleFlow scopes."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-starter-spring-boot-core"))
    api(libs.spring.test)
    api(libs.spring.boot.test)

    testImplementation(project(":pickleflow-processor"))
    testImplementation(project(":pickleflow-runner-junit5"))
    testAnnotationProcessor(project(":pickleflow-processor"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.test {
    modularity.inferModulePath.set(false)
}
