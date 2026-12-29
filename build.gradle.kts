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
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.Zip
import javax.inject.Inject

plugins {
    base
    id("pickleflow.coverage-aggregation")
}

group = "io.github.pickleflow"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")

repositories {
    mavenCentral()
}

// The published modules settings.gradle.kts declares: what the release stages.
@Suppress("UNCHECKED_CAST")
val publishedProjects: List<String> = extra["pickleflow.publishedModules"] as List<String>

// Qodana, as the CI job runs it, on this machine and without Docker: the pre-push hook in .githooks runs it, so a
// push with a problem Qodana finds is refused before CI would fail on it.
val qodanaResults: Provider<Directory> = layout.buildDirectory.dir("qodana/results")
val qodana = tasks.register<Exec>("qodana") {
    group = "verification"
    description = "Runs Qodana natively with qodana.yaml, failing on any problem. Needs the Qodana CLI."
    val project = rootDir.absolutePath
    val results = qodanaResults.get().asFile.absolutePath
    val arguments = listOf("scan", "--within-docker", "false", "--project-dir", project, "--results-dir", results,
        "--fail-threshold", "0", "--print-problems")
    doFirst {
        // the CLI by its absolute path: the process Gradle starts need not see the PATH this build was started with
        val qodanaCli = (System.getenv("PATH").orEmpty().split(File.pathSeparator) +
            listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"))
            .map { File(it, "qodana") }
            .firstOrNull { it.canExecute() }
            ?: throw GradleException("The qodana task needs the Qodana CLI on the PATH: brew install " +
                "jetbrains/utils/qodana, or see https://www.jetbrains.com/help/qodana/deploy-qodana.html")
        commandLine(listOf(qodanaCli.absolutePath) + arguments)
    }
}

// The repository's hooks, .githooks: set once on a clone by the first check that runs off CI.
val installGitHooks = tasks.register<Exec>("installGitHooks") {
    group = "build setup"
    description = "Makes git run the repository's hooks in .githooks, such as Qodana before a push."
    commandLine("git", "config", "core.hooksPath", ".githooks")
    onlyIf("not on CI, where nothing pushes") { System.getenv("CI") == null }
    onlyIf("not set already") {
        providers.exec {
            commandLine("git", "config", "--get", "core.hooksPath")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim() != ".githooks"
    }
}

tasks.named("check") {
    dependsOn(installGitHooks)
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
    description = "Stages every published non-SNAPSHOT PickleFlow artifact into build/release-staging."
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
