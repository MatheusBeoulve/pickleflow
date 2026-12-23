@file:Suppress("UnstableApiUsage") // @Incubating Gradle DSL API

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Task
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Delete
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.Zip
import org.gradle.testing.jacoco.plugins.JacocoCoverageReport
import org.gradle.testing.jacoco.tasks.JacocoReport
import javax.inject.Inject

plugins {
    base
    `jacoco-report-aggregation`
}

group = "io.github.matheusbeoulve.pickleflow"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")

repositories {
    mavenCentral()
}

dependencies {
    // Core
    jacocoAggregation(project(":pickleflow-annotation-api"))
    jacocoAggregation(project(":pickleflow-platform-api"))
    jacocoAggregation(project(":pickleflow-glue-annotation-api"))
    jacocoAggregation(project(":pickleflow-glue-model-api"))
    jacocoAggregation(project(":pickleflow-glue-rules"))
    jacocoAggregation(project(":pickleflow-runtime"))

    // Indexer & Build Plugins
    jacocoAggregation(project(":pickleflow-indexer-api"))
    jacocoAggregation(project(":pickleflow-indexer"))
    jacocoAggregation(project(":pickleflow-gradle-plugin"))
    jacocoAggregation(project(":pickleflow-maven-plugin"))
    jacocoAggregation(project(":pickleflow-cucumber-dialect"))
    jacocoAggregation(project(":pickleflow-cucumber"))

    // Gherkin toolkit & dialects
    jacocoAggregation(project(":pickleflow-gherkin-model"))
    jacocoAggregation(project(":pickleflow-gherkin-api"))
    jacocoAggregation(project(":pickleflow-gherkin-syntax"))
    jacocoAggregation(project(":pickleflow-gherkin"))
    jacocoAggregation(project(":pickleflow-gherkin-jvm"))
    jacocoAggregation(project(":pickleflow-gherkin-dialect-es"))
    jacocoAggregation(project(":pickleflow-gherkin-dialect-pt"))

    // Config
    jacocoAggregation(project(":pickleflow-config-api"))
    jacocoAggregation(project(":pickleflow-config-smallrye"))
    jacocoAggregation(project(":pickleflow-config-spring"))
    jacocoAggregation(project(":pickleflow-config-micronaut"))

    // Injection
    jacocoAggregation(project(":pickleflow-injection-api"))
    jacocoAggregation(project(":pickleflow-injection-guice"))
    jacocoAggregation(project(":pickleflow-injection-spring"))
    jacocoAggregation(project(":pickleflow-injection-micronaut"))

    // Reporting
    jacocoAggregation(project(":pickleflow-reporting-api"))
    jacocoAggregation(project(":pickleflow-reporting-console"))
    jacocoAggregation(project(":pickleflow-reporting-junit-xml"))
    jacocoAggregation(project(":pickleflow-reporting-results"))
    jacocoAggregation(project(":pickleflow-reporting-teamcity"))
    jacocoAggregation(project(":pickleflow-reporting-events"))

    // Runners
    jacocoAggregation(project(":pickleflow-runner-core"))
    jacocoAggregation(project(":pickleflow-runner-junit5"))
    jacocoAggregation(project(":pickleflow-runner-testng"))

    // Starters
    jacocoAggregation(project(":pickleflow-starter-standalone-core"))
    jacocoAggregation(project(":pickleflow-starter-standalone"))
    jacocoAggregation(project(":pickleflow-starter-standalone-testng"))
    jacocoAggregation(project(":pickleflow-starter-spring-boot-core"))
    jacocoAggregation(project(":pickleflow-starter-spring-boot"))
    jacocoAggregation(project(":pickleflow-starter-spring-boot-testng"))
    jacocoAggregation(project(":pickleflow-starter-spring-boot-test"))
    jacocoAggregation(project(":pickleflow-starter-micronaut-core"))
    jacocoAggregation(project(":pickleflow-starter-micronaut"))

    // Interchange
    jacocoAggregation(project(":pickleflow-interchange"))

    // CLI
    jacocoAggregation(project(":pickleflow-cli"))
}

reporting {
    reports {
        register<JacocoCoverageReport>("testCodeCoverageReport") {
            testSuiteName.set("test")
        }
    }
}

tasks.named("check") {
    dependsOn(tasks.named<JacocoReport>("testCodeCoverageReport"))
}

abstract class InstallLocalPluginsTask : DefaultTask() {

    @Suppress("unused") // used by Gradle (@get:InputFiles)
    @get:InputFiles
    abstract val pluginZips: ConfigurableFileCollection

    @Suppress("unused") // used by Gradle (@get:Input)
    @get:Optional
    @get:Input
    abstract val configuredPluginsDir: Property<String>

    @Suppress("unused") // used by Gradle (@get:Inject)
    @get:Inject
    abstract val fs: FileSystemOperations

    @Suppress("unused") // used by Gradle (@get:Inject)
    @get:Inject
    abstract val archives: ArchiveOperations

    @Suppress("unused") // used by Gradle (@TaskAction)
    @TaskAction
    fun install() {
        val targetDir = resolvePluginsDirectory()
        targetDir.mkdirs()

        fs.delete {
            delete(
                targetDir.resolve("pickleflow-intellij"),
                targetDir.resolve("pickleflow-intellij-gherkin"),
                targetDir.resolve("pickleflow-intellij-java")
            )
        }

        pluginZips.files.forEach { zip ->
            fs.copy {
                from(archives.zipTree(zip))
                into(targetDir)
            }
        }

        logger.lifecycle("Installed PickleFlow plugins into: ${targetDir.absolutePath}")
        logger.lifecycle("Restart IntelliJ IDEA (or set -Didea.auto.reload.plugins=true in custom VM options) to load updates.")
    }

    @Suppress("unused") // called locally by install() in Gradle Kotlin DSL script
    private fun resolvePluginsDirectory(): File {
        val override = configuredPluginsDir.orNull?.trim()?.takeIf { it.isNotEmpty() }
        if (override != null) {
            val expanded = if (override.startsWith("~/")) {
                System.getProperty("user.home") + override.substring(1)
            } else {
                override
            }
            return File(expanded)
        }

        val osName = System.getProperty("os.name").lowercase()
        val userHome = System.getProperty("user.home")
        val jetbrainsBase = when {
            osName.contains("mac") -> File(userHome, "Library/Application Support/JetBrains")
            osName.contains("win") -> File(System.getenv("APPDATA") ?: userHome, "JetBrains")
            else -> File(userHome, ".local/share/JetBrains")
        }

        val ideDir = jetbrainsBase.listFiles()
            ?.filter { it.isDirectory && (it.name.startsWith("IntelliJIdea") || it.name.startsWith("IdeaIC")) }
            ?.maxByOrNull { it.name }
            ?: throw GradleException(
                "Could not find a local IntelliJ IDEA plugins directory under '${jetbrainsBase.absolutePath}'. " +
                    "Pass -PideaPluginsDir=/path/to/plugins or set IDEA_PLUGINS_DIR."
            )

        return ideDir.resolve("plugins")
    }
}

tasks.register<InstallLocalPluginsTask>("installLocalPlugins") {
    group = "intellij platform"
    description = "Builds and installs both PickleFlow IntelliJ plugins into a local IntelliJ IDEA plugins directory (override with -PideaPluginsDir=... or IDEA_PLUGINS_DIR)."
    outputs.upToDateWhen { false }
    configuredPluginsDir.set(
        providers.gradleProperty("ideaPluginsDir")
            .orElse(providers.environmentVariable("IDEA_PLUGINS_DIR"))
    )
    pluginZips.from(
        project(":pickleflow-intellij-gherkin").tasks.named("buildPlugin"),
        project(":pickleflow-intellij-java").tasks.named("buildPlugin")
    )
}

val publishedProjects: List<String> = listOf(
    ":pickleflow-bom",
    ":pickleflow-annotation-api",
    ":pickleflow-platform-api",
    ":pickleflow-glue-annotation-api",
    ":pickleflow-glue-model-api",
    ":pickleflow-glue-rules",
    ":pickleflow-runtime",
    ":pickleflow-indexer-api",
    ":pickleflow-indexer",
    ":pickleflow-gradle-plugin",
    ":pickleflow-maven-plugin",
    ":pickleflow-cucumber-dialect",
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
    ":pickleflow-config-micronaut",
    ":pickleflow-injection-api",
    ":pickleflow-injection-guice",
    ":pickleflow-injection-spring",
    ":pickleflow-injection-micronaut",
    ":pickleflow-reporting-api",
    ":pickleflow-reporting-console",
    ":pickleflow-reporting-junit-xml",
    ":pickleflow-reporting-results",
    ":pickleflow-reporting-teamcity",
    ":pickleflow-reporting-events",
    ":pickleflow-runner-core",
    ":pickleflow-runner-junit5",
    ":pickleflow-runner-testng",
    ":pickleflow-starter-standalone-core",
    ":pickleflow-starter-standalone",
    ":pickleflow-starter-standalone-testng",
    ":pickleflow-starter-spring-boot-core",
    ":pickleflow-starter-spring-boot",
    ":pickleflow-starter-spring-boot-testng",
    ":pickleflow-starter-spring-boot-test",
    ":pickleflow-starter-micronaut-core",
    ":pickleflow-starter-micronaut",
    ":pickleflow-interchange",
    ":pickleflow-cli"
)

val releaseStagingDir: Provider<Directory> = layout.buildDirectory.dir("release-staging")
val releaseVersionPattern: Regex = Regex("^\\d+\\.\\d+\\.\\d+([.-][0-9A-Za-z.-]+)?$")

val verifyReleaseVersion: TaskProvider<Task> = tasks.register("verifyReleaseVersion") {
    group = "publishing"
    description = "Verifies that the configured version is a valid non-SNAPSHOT release version."
    val ver = project.version.toString()
    doLast {
        if (ver.endsWith("-SNAPSHOT", ignoreCase = true)) {
            throw GradleException(
                "Refusing to release SNAPSHOT version '$ver'. Pass a non-SNAPSHOT -Pversion=<x.y.z> -PprojectVersion=<x.y.z>."
            )
        }
        if (!releaseVersionPattern.matches(ver)) {
            throw GradleException(
                "Invalid release version '$ver'. Expected semantic version like '0.1.0' or '0.1.0-rc.1'."
            )
        }
    }
}

val cleanReleaseStaging: TaskProvider<Delete> = tasks.register<Delete>("cleanReleaseStaging") {
    group = "publishing"
    description = "Cleans the local Maven Central release staging directory."
    delete(releaseStagingDir)
}

val stageReleaseTasks: List<String> = publishedProjects.map { "$it:publishAllPublicationsToReleaseStagingRepository" }
publishedProjects.forEach { path ->
    project(path).tasks.matching { it.name == "publishAllPublicationsToReleaseStagingRepository" }.configureEach {
        mustRunAfter(cleanReleaseStaging)
    }
}

val stageMavenCentralRelease: TaskProvider<Task> = tasks.register("stageMavenCentralRelease") {
    group = "publishing"
    description = "Stages all 44 non-SNAPSHOT PickleFlow artifacts into build/release-staging."
    dependsOn(verifyReleaseVersion, cleanReleaseStaging)
    dependsOn(stageReleaseTasks)
}

tasks.register<Zip>("bundleMavenCentralRelease") {
    group = "publishing"
    description = "Creates a signed Sonatype Central Portal bundle ZIP for non-SNAPSHOT releases."
    dependsOn(stageMavenCentralRelease)
    from(releaseStagingDir) {
        exclude("**/maven-metadata.xml*")
    }
    archiveFileName.set(provider { "pickleflow-maven-central-${project.version}.zip" })
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))

    val requireSigning = providers.gradleProperty("requireSigning")
        .map(String::toBoolean)
        .getOrElse(false)
    doFirst {
        if (requireSigning) {
            val stagingRoot = releaseStagingDir.get().asFile
            val missingAsc = stagingRoot.walkTopDown()
                .filter { it.isFile && it.extension == "pom" }
                .filter { !File(it.parentFile, "${it.name}.asc").isFile }
                .map { it.relativeTo(stagingRoot).invariantSeparatorsPath }
                .toList()
            if (missingAsc.isNotEmpty()) {
                throw GradleException("Missing PGP signature (.asc) files for staged POMs: $missingAsc")
            }
        }
    }
}
