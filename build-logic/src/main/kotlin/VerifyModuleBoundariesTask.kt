import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Verifies that a module depends only on what its layer allows. Every module's layer is declared next to its
 * `module(...)` line in settings.gradle.kts; dependencies are named here by the directory of the module they point at.
 *
 * Besides the layers, the host a module belongs to is checked: a module under `jvm/` knows the JVM a user's glue is
 * written for, any other module knows no host language and may not depend on one that does.
 */
@CacheableTask
abstract class VerifyModuleBoundariesTask : DefaultTask() {

    enum class Layer {
        CONTRACT,
        LIBRARY,
        ADAPTER,
        RUNNER,
        STARTER,
        TOOL,
        TEST_KIT,
        INTEGRATION_TEST,
        BOM,
        SITE
    }

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val relativeDir: Property<String>

    /** Every module's directory and the layer settings.gradle.kts declares for it. */
    @get:Input
    abstract val moduleLayers: MapProperty<String, String>

    @get:Input
    abstract val mainProjectDeps: MapProperty<String, List<String>>

    @get:Input
    abstract val mainExternalDeps: MapProperty<String, List<String>>

    /**
     * The project dependencies of every source set besides `main`, by configuration: tests, test fixtures,
     * integration tests and any other, all held to what a module's tests may depend on.
     */
    @get:Input
    abstract val testProjectDeps: MapProperty<String, List<String>>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val moduleInfoFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val metaInfServicesFiles: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val dir = relativeDir.get()
        val layer = layerOf(dir)
        val violations = mutableListOf<String>()

        val allowed: Set<Layer>? = ALLOWED_MAIN_DEPENDENCIES[layer]
        if (allowed != null) {
            forEachDependency(mainProjectDeps.get()) { config, target, targetLayer ->
                if (targetLayer !in allowed && !(layer == Layer.STARTER && isOwnStackCore(dir, target))) {
                    violations.add(
                        "$layer module '$dir' may not depend on '$target' ($targetLayer) in '$config': " +
                            "a $layer depends only on ${allowed.joinToString()}"
                    )
                }
            }
        }
        if (layer in LAYERS_WITHOUT_RUNNERS_IN_TESTS) {
            forEachDependency(testProjectDeps.get()) { config, target, targetLayer ->
                if (targetLayer == Layer.RUNNER || targetLayer == Layer.STARTER) {
                    violations.add("Module '$dir' must not depend on '$target' ($targetLayer) in '$config'")
                }
            }
        }
        if (layer == Layer.CONTRACT) {
            verifyContract(dir, violations)
        }
        if (layer !in UNCHECKED_LAYERS) {
            verifyHost(dir, violations)
        }
        verifyInternalPackagesUnexported(dir, violations)

        if (violations.isNotEmpty()) {
            val details = violations.joinToString(separator = "\n  - ", prefix = "  - ")
            throw GradleException(
                "Module boundary violation(s) in ${projectPath.get()} ($dir, layer=$layer):\n$details"
            )
        }
    }

    private fun layerOf(dir: String): Layer {
        val name = moduleLayers.get()[dir]
            ?: throw GradleException("Module '$dir' has no layer: declare it with module(...) in settings.gradle.kts")
        return Layer.valueOf(name)
    }

    private fun forEachDependency(
        dependencies: Map<String, List<String>>,
        action: (config: String, target: String, targetLayer: Layer) -> Unit
    ) {
        dependencies.forEach { (config, targets) -> targets.forEach { action(config, it, layerOf(it)) } }
    }

    private fun verifyContract(dir: String, violations: MutableList<String>) {
        mainExternalDeps.get().forEach { (config, coords) ->
            coords.forEach { coord ->
                if (coord !in ALLOWED_CONTRACT_EXTERNAL_DEPS) {
                    violations.add("Contract module '$dir' must not declare external dependency '$coord' in '$config'")
                }
            }
        }
        moduleInfoFiles.files.forEach { file ->
            val stripped = stripComments(file.readText(Charsets.UTF_8))
            if (PROVIDES_DIRECTIVE.containsMatchIn(stripped)) {
                violations.add("Contract module '$dir' must not declare a JPMS 'provides' directive in module-info.java")
            }
        }
        if (!metaInfServicesFiles.isEmpty) {
            val names = metaInfServicesFiles.files.map(File::getName).sorted().joinToString(", ")
            violations.add("Contract module '$dir' must not ship META-INF/services registrations ($names)")
        }
    }

    /** A package named `internal` is how its module works, not what it offers: module-info.java never exports it. */
    private fun verifyInternalPackagesUnexported(dir: String, violations: MutableList<String>) {
        moduleInfoFiles.files.forEach { file ->
            val stripped = stripComments(file.readText(Charsets.UTF_8))
            EXPORTS_DIRECTIVE.findAll(stripped).map { it.groupValues[1] }
                .filter { pkg -> pkg.split('.').contains("internal") }
                .forEach { pkg ->
                    violations.add("Module '$dir' must not export its internal package '$pkg' in module-info.java")
                }
        }
    }

    /** A module knowing no host language may not depend on one that does; hosts never depend on each other. */
    private fun verifyHost(dir: String, violations: MutableList<String>) {
        val host = hostOf(dir)
        (mainProjectDeps.get() + testProjectDeps.get()).forEach { (config, targets) ->
            targets.forEach { target ->
                val targetHost = hostOf(target)
                if (targetHost != NEUTRAL && targetHost != host) {
                    val what = if (host == NEUTRAL) "Language-neutral module" else "Module of host '$host'"
                    violations.add(
                        "$what '$dir' may not depend on '$target' of host '$targetHost' in '$config'"
                    )
                }
            }
        }
    }

    companion object {
        const val NEUTRAL = "neutral"

        private val CONTRACT_AND_LIBRARY = setOf(Layer.CONTRACT, Layer.LIBRARY)

        private val ALLOWED_MAIN_DEPENDENCIES: Map<Layer, Set<Layer>> = mapOf(
            Layer.CONTRACT to setOf(Layer.CONTRACT),
            Layer.LIBRARY to CONTRACT_AND_LIBRARY,
            Layer.ADAPTER to setOf(Layer.CONTRACT),
            Layer.RUNNER to CONTRACT_AND_LIBRARY + Layer.RUNNER,
            Layer.STARTER to CONTRACT_AND_LIBRARY + setOf(Layer.ADAPTER, Layer.RUNNER),
            Layer.TOOL to CONTRACT_AND_LIBRARY + setOf(Layer.ADAPTER, Layer.RUNNER, Layer.TOOL),
            Layer.TEST_KIT to CONTRACT_AND_LIBRARY
        )
        private val LAYERS_WITHOUT_RUNNERS_IN_TESTS =
            setOf(Layer.CONTRACT, Layer.LIBRARY, Layer.ADAPTER, Layer.TEST_KIT)
        private val UNCHECKED_LAYERS = setOf(Layer.INTEGRATION_TEST, Layer.BOM, Layer.SITE)

        private val ALLOWED_CONTRACT_EXTERNAL_DEPS = setOf("org.jspecify:jspecify")
        private val HOSTS = setOf("jvm")
        private val BLOCK_COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        private val LINE_COMMENT = Regex("//[^\\r\\n]*")
        private val PROVIDES_DIRECTIVE = Regex("\\bprovides\\s+")
        private val EXPORTS_DIRECTIVE = Regex("\\bexports\\s+([\\w.]+)")

        /**
         * The configurations declaring the dependencies of every source set besides `main`, such as `test`,
         * `testFixtures` and `integrationTest`: those that exist in the project, each once.
         */
        fun testSideConfigurations(sourceSets: SourceSetContainer, configurations: ConfigurationContainer): List<String> =
            sourceSets.filter { it.name != SourceSet.MAIN_SOURCE_SET_NAME }
                .flatMap { set ->
                    listOf(
                        set.apiConfigurationName,
                        set.implementationConfigurationName,
                        set.compileOnlyApiConfigurationName,
                        set.compileOnlyConfigurationName,
                        set.runtimeOnlyConfigurationName
                    )
                }
                .distinct()
                .filter { configurations.findByName(it) != null }

        /** The host language a module knows: the top folder it sits in, when that is a host's; otherwise none. */
        fun hostOf(relativeDir: String): String {
            val top = relativeDir.trim('/').substringBefore('/')
            return if (top in HOSTS) top else NEUTRAL
        }

        /**
         * A starter builds on the runner-agnostic core of its own stack (`<stack>/core` beside it), and on no other
         * starter.
         */
        fun isOwnStackCore(dir: String, target: String): Boolean {
            val stack = dir.substringBeforeLast('/')
            return target == "$stack/core" && dir != target
        }

        private fun stripComments(source: String): String =
            LINE_COMMENT.replace(BLOCK_COMMENT.replace(source, " "), "")
    }
}
