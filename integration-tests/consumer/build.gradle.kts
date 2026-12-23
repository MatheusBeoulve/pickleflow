import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider

plugins {
    id("pickleflow.java-conventions")
}

description = "End-to-end consumer ergonomics verification from blank Gradle and Maven projects using published PickleFlow artifacts."

dependencies {
    testImplementation(gradleTestKit())
}

// Every module a release publishes, as settings.gradle.kts declares them: the sample builds may use any.
@Suppress("UNCHECKED_CAST")
val publishedProjects: List<String> = extra["pickleflow.publishedModules"] as List<String>

val consumerRepoDir: Provider<Directory> = rootProject.layout.buildDirectory.dir("consumer-m2")

val sampleProjects: Directory = layout.projectDirectory.dir("src/test/projects")

// What the sample builds get from the consumer repository, resolved from the projects that publish it. The repository
// itself is no input: its snapshots are named by when they were published, so it differs on every build.
val publishedArtifacts = configurations.register("publishedArtifacts") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

dependencies {
    add(publishedArtifacts.name, platform(project(":pickleflow-bom")))
    publishedProjects.filter { it != ":pickleflow-bom" }.forEach { add(publishedArtifacts.name, project(it)) }
}

// Where the sample builds keep what they download from Maven Central, from one run to the next: CI caches it.
val downloadsDir: File = gradle.gradleUserHomeDir.resolve("pickleflow-consumer-it")

tasks.named<Test>("test") {
    dependsOn(publishedProjects.map { "$it:publishAllPublicationsToConsumerRepoRepository" })
    inputs.files(publishedArtifacts).withNormalizer(ClasspathNormalizer::class).withPropertyName("publishedArtifacts")
    systemProperty("pickleflow.consumer.repo", consumerRepoDir.get().asFile.absolutePath)
    jvmArgumentProviders.add(DownloadsDir(downloadsDir))
    systemProperty("pickleflow.version", project.version.toString())
    inputs.dir(sampleProjects).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("sampleProjects")
    systemProperty("pickleflow.samples", sampleProjects.asFile.absolutePath)
}

// The downloads directory is where the sample builds look first, not what they build: not an input of the test.
class DownloadsDir(@get:Internal val dir: File) : CommandLineArgumentProvider {
    override fun asArguments(): List<String> = listOf("-Dpickleflow.downloads=${dir.absolutePath}")
}
