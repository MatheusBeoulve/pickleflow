import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider

plugins {
    id("pickleflow.java-conventions")
}

description = "End-to-end consumer ergonomics verification from blank Gradle and Maven projects using published PickleFlow artifacts."

dependencies {
    testImplementation(gradleTestKit())
}

val publishedProjects: List<String> = listOf(
    ":pickleflow-bom",
    ":pickleflow-annotation-api",
    ":pickleflow-platform-api",
    ":pickleflow-glue-annotation-api",
    ":pickleflow-runtime",
    ":pickleflow-indexer-api",
    ":pickleflow-indexer",
    ":pickleflow-gradle-plugin",
    ":pickleflow-maven-plugin",
    ":pickleflow-cucumber",
    ":pickleflow-gherkin-model",
    ":pickleflow-gherkin-api",
    ":pickleflow-gherkin-syntax",
    ":pickleflow-gherkin",
    ":pickleflow-gherkin-jvm",
    ":pickleflow-gherkin-wasm",
    ":pickleflow-gherkin-dialect-es",
    ":pickleflow-gherkin-dialect-pt",
    ":pickleflow-config-api",
    ":pickleflow-config-smallrye",
    ":pickleflow-config-spring",
    ":pickleflow-injection-api",
    ":pickleflow-injection-guice",
    ":pickleflow-injection-spring",
    ":pickleflow-reporting-api",
    ":pickleflow-reporting-console",
    ":pickleflow-reporting-junit-xml",
    ":pickleflow-reporting-results",
    ":pickleflow-reporting-teamcity",
    ":pickleflow-reporting-events",
    ":pickleflow-interchange",
    ":pickleflow-runner-core",
    ":pickleflow-runner-junit5",
    ":pickleflow-runner-testng",
    ":pickleflow-starter-standalone-core",
    ":pickleflow-starter-standalone",
    ":pickleflow-starter-standalone-testng",
    ":pickleflow-starter-spring-boot-core",
    ":pickleflow-starter-spring-boot",
    ":pickleflow-starter-spring-boot-testng",
    ":pickleflow-cli"
)

val consumerRepoDir: Provider<Directory> = rootProject.layout.buildDirectory.dir("consumer-m2")

tasks.named<Test>("test") {
    dependsOn(publishedProjects.map { "$it:publishAllPublicationsToConsumerRepoRepository" })
    systemProperty("pickleflow.consumer.repo", consumerRepoDir.get().asFile.absolutePath)
    systemProperty("pickleflow.version", project.version.toString())
}

val sampleProjects = layout.projectDirectory.dir("src/test/projects")

tasks.named<Test>("test") {
    inputs.dir(sampleProjects).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("sampleProjects")
    systemProperty("pickleflow.samples", sampleProjects.asFile.absolutePath)
}
