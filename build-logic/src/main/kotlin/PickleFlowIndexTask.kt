import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileTree
import org.gradle.api.logging.Logging
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.gradle.workers.WorkerExecutor
import java.io.File
import java.nio.file.Path
import javax.inject.Inject

/**
 * Runs {@code io.github.pickleflow.indexer.PickleFlowIndexer} inside an isolated Gradle worker over compiled JVM bytecode
 * (Java, Kotlin, Groovy, Scala) — no {@code javac} annotation processor, no {@code kapt}, no {@code Set.of("*")}.
 */
@CacheableTask
abstract class PickleFlowIndexTask : DefaultTask() {

    @get:Inject
    abstract val workerExecutor: WorkerExecutor

    @get:Input
    abstract val projectId: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classesDirs: ConfigurableFileCollection

    @get:Classpath
    abstract val dependencyClasspath: ConfigurableFileCollection

    @get:Classpath
    abstract val indexerClasspath: ConfigurableFileCollection

    /** Explicit feature directories, read from where they are; empty to find the features among the resources. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:Optional
    abstract val featureDirs: ConfigurableFileCollection

    /** The specification reads explicit feature directories from their absolute paths, so those paths are inputs. */
    @Suppress("unused") // used by Gradle (@Input)
    @get:Input
    val featureDirLocations: List<String>
        get() = featureDirs.files.filter(File::isDirectory).map(File::getAbsolutePath)

    /** The source directories copied to the class path, where features are found by default. */
    @get:Internal
    abstract val resourceDirs: ConfigurableFileCollection

    @Suppress("unused") // used by Gradle (@InputFiles)
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val resourceFeatures: FileTree
        get() = resourceDirs.asFileTree.matching { include("**/*.feature") }

    /** Whether the classes are a library's: glue indexed for other projects, no features, no specification. */
    @get:Input
    @get:Optional
    abstract val library: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val featureUris: ListProperty<String>

    @get:Input
    @get:Optional
    abstract val parallel: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val classpathPrefixes: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun index() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()

        val queue = workerExecutor.classLoaderIsolation {
            classpath.from(indexerClasspath)
        }
        queue.submit(IndexWorkAction::class.java) {
            projectId.set(this@PickleFlowIndexTask.projectId)
            classesDirs.set(this@PickleFlowIndexTask.classesDirs.files.filter(File::isDirectory).map(File::getAbsolutePath))
            dependencyClasspath.set(this@PickleFlowIndexTask.dependencyClasspath.files.map(File::getAbsolutePath))
            featureDirs.set(this@PickleFlowIndexTask.featureDirs.files.filter(File::isDirectory).map(File::getAbsolutePath))
            resourceDirs.set(this@PickleFlowIndexTask.resourceDirs.files.filter(File::isDirectory).map(File::getAbsolutePath))
            library.set(this@PickleFlowIndexTask.library.getOrElse(false))
            featureUris.set(this@PickleFlowIndexTask.featureUris.getOrElse(emptyList()))
            classpathPrefixes.set(this@PickleFlowIndexTask.classpathPrefixes.getOrElse(emptyList()))
            parallel.set(this@PickleFlowIndexTask.parallel.getOrElse(true))
            outputDir.set(out.absolutePath)
        }
    }

    interface IndexParameters : WorkParameters {
        val projectId: Property<String>
        val classesDirs: ListProperty<String>
        val dependencyClasspath: ListProperty<String>
        val featureDirs: ListProperty<String>
        val featureUris: ListProperty<String>
        val resourceDirs: ListProperty<String>
        val library: Property<Boolean>
        val classpathPrefixes: ListProperty<String>
        val parallel: Property<Boolean>
        val outputDir: Property<String>
    }

    abstract class IndexWorkAction : WorkAction<IndexParameters> {
        private val logger = Logging.getLogger(PickleFlowIndexTask::class.java)

        override fun execute() {
            val loader = IndexWorkAction::class.java.classLoader
            val indexerClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer")
            val optionsClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer\$Options")
            val resultClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer\$Result")

            val classPaths: List<Path> = parameters.classesDirs.get().map(Path::of)
            val cpPaths: List<Path> = parameters.dependencyClasspath.get().map(Path::of)
            val featPaths: List<Path> = parameters.featureDirs.get().map(Path::of)
            val featUris: List<String> = parameters.featureUris.get()
            val prefixes: List<String> = parameters.classpathPrefixes.get()
            val isParallel: Boolean = parameters.parallel.get()
            val outPath: Path = Path.of(parameters.outputDir.get())

            val ctor = optionsClass.getConstructor(
                String::class.java,
                List::class.java,
                Path::class.java,
                List::class.java,
                List::class.java,
                List::class.java,
                Boolean::class.javaPrimitiveType,
                List::class.java,
                List::class.java,
                List::class.java,
                Boolean::class.javaPrimitiveType
            )
            val options = ctor.newInstance(
                parameters.projectId.get(),
                classPaths,
                outPath,
                cpPaths,
                featPaths,
                prefixes,
                isParallel,
                emptyList<Any>(),
                featUris,
                parameters.resourceDirs.get().map(Path::of),
                parameters.library.get()
            )

            val runMethod = indexerClass.getMethod("run", optionsClass)
            val result = runMethod.invoke(null, options)

            val warnings = resultClass.getMethod("warnings").invoke(result) as List<*>
            warnings.forEach { logger.warn("PickleFlow: {}", it) }

            val success = resultClass.getMethod("success").invoke(result) as Boolean
            if (!success) {
                val errors = resultClass.getMethod("errors").invoke(result) as List<*>
                throw GradleException("PickleFlow indexing failed:\n  - " + errors.joinToString("\n  - "))
            }
        }
    }
}
