import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import javax.inject.Inject

plugins {
    id("org.jetbrains.intellij.platform") version "2.20.1" apply false
}

val mavenRoot = rootDir.resolve("../..")

/**
 * The jar Maven built for the module whose `target` directory is [relativeTargetDir]. Resolved lazily, when a task
 * needs it, and refused unless there is exactly one and it is newer than the module's `pom.xml` and `src/main`, so a
 * forgotten `./mvnw install` fails the build instead of shipping old code.
 */
fun builtModuleJar(relativeTargetDir: String): FileCollection = files(provider {
    val targetDir = mavenRoot.resolve(relativeTargetDir).normalize()
    val moduleDir = targetDir.parentFile
    val jars = targetDir.listFiles { file ->
        file.isFile && file.name.endsWith(".jar")
            && !file.name.endsWith("-sources.jar")
            && !file.name.endsWith("-javadoc.jar")
            && !file.name.startsWith("original-")
    }.orEmpty().toList()
    val jar = jars.singleOrNull() ?: throw GradleException(
        "Expected exactly one built jar in $targetDir, found ${jars.map { it.name }}. " +
            "Run ./mvnw install from the repository root (after ./mvnw clean if old versions are left)."
    )
    val newestSource = (moduleDir.resolve("src/main").walkTopDown().filter { it.isFile } + moduleDir.resolve("pom.xml"))
        .filter { it.exists() }
        .maxOfOrNull { it.lastModified() } ?: 0L
    if (newestSource > jar.lastModified()) {
        throw GradleException("${jar.name} is older than the sources of $moduleDir. Run ./mvnw install from the repository root.")
    }
    jar
})

extra["pickleflowGherkinJars"] = files(
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-syntax/target"),
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-model/target"),
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-api/target"),
    builtModuleJar("pickleflow-expression-api/target")
)

// The dialect files of a project are JSON, which gherkin-jvm's ClasspathDialects reads with Jakarta JSON
extra["pickleflowDialectJars"] = files(
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-jvm/target")
)

// The dialect jars a project adds for features in Spanish and Portuguese, libraries of the integration tests' projects
extra["pickleflowDialectDataJars"] = files(
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-dialects-parent/pickleflow-gherkin-dialect-es/target"),
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-dialects-parent/pickleflow-gherkin-dialect-pt/target")
)

extra["pickleflowAnnotationJars"] = files(
    builtModuleJar("pickleflow-annotation-api/target"),
    builtModuleJar("pickleflow-glue-annotation-api/target")
)

extra["pickleflowItApiJars"] = files(
    builtModuleJar("pickleflow-platform-api/target"),
    builtModuleJar("pickleflow-processor-api/target"),
    builtModuleJar("pickleflow-injection-api/target")
)

extra["pickleflowItFixturesDir"] = mavenRoot.resolve("pickleflow-it-parent/pickleflow-it-fixtures/src/main/resources")
extra["pickleflowExecutionItDir"] = mavenRoot.resolve("pickleflow-it-parent/pickleflow-execution-it")

subprojects {
    apply(plugin = "java")

    group = "io.pickleflow.editor"
    version = "0.1.0-SNAPSHOT"

    configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(21)
    }

    repositories {
        mavenCentral()
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }
}

abstract class InstallLocalPluginsTask : DefaultTask() {

    @get:InputFiles
    abstract val pluginZips: ConfigurableFileCollection

    @get:Optional
    @get:Input
    abstract val configuredPluginsDir: Property<String>

    @get:Inject
    abstract val fs: FileSystemOperations

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun install() {
        val targetDir = resolvePluginsDirectory()
        targetDir.mkdirs()

        // Remove previous installs (including legacy single-plugin directory if present)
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

evaluationDependsOn(":pickleflow-intellij-gherkin")
evaluationDependsOn(":pickleflow-intellij-java")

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
