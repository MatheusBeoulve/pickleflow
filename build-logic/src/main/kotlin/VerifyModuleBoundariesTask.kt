import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Verifies module-layer boundaries and prohibits upward/cross-domain leakage in library modules.
 */
@CacheableTask
abstract class VerifyModuleBoundariesTask : DefaultTask() {

    enum class Layer {
        API,
        DOMAIN_IMPL,
        CORE_IMPL,
        PROCESSOR,
        RUNNER,
        STARTER,
        LANGUAGE_NEUTRAL_TOOL,
        OTHER
    }

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val relativeDir: Property<String>

    @get:Input
    abstract val mainProjectDeps: MapProperty<String, List<String>>

    @get:Input
    abstract val mainExternalDeps: MapProperty<String, List<String>>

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
        val layer = classify(dir)
        val violations = mutableListOf<String>()

        when (layer) {
            Layer.API -> verifyApi(dir, violations)
            Layer.DOMAIN_IMPL -> verifyDomainImpl(dir, violations)
            Layer.CORE_IMPL -> verifyCoreImpl(violations)
            Layer.PROCESSOR -> verifyProcessor(dir, violations)
            Layer.RUNNER -> verifyRunner(violations)
            Layer.STARTER -> verifyStarter(dir, violations)
            Layer.LANGUAGE_NEUTRAL_TOOL -> verifyLanguageNeutralTool(dir, violations)
            Layer.OTHER -> {}
        }

        if (violations.isNotEmpty()) {
            val details = violations.joinToString(separator = "\n  - ", prefix = "  - ")
            throw GradleException(
                "Module boundary violation(s) in ${projectPath.get()} ($dir, layer=$layer):\n$details"
            )
        }
    }

    private fun verifyApi(dir: String, violations: MutableList<String>) {
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                if (classify(target) != Layer.API) {
                    violations.add(
                        "API module '$dir' must only depend on API modules in '$config', found '$target' (${classify(target)})"
                    )
                }
            }
        }
        mainExternalDeps.get().forEach { (config, coords) ->
            coords.forEach { coord ->
                if (coord !in ALLOWED_API_EXTERNAL_DEPS) {
                    violations.add(
                        "API module '$dir' must not declare external dependency '$coord' in '$config'"
                    )
                }
            }
        }
        moduleInfoFiles.files.forEach { file ->
            val stripped = stripComments(file.readText(Charsets.UTF_8))
            if (PROVIDES_DIRECTIVE.containsMatchIn(stripped)) {
                violations.add(
                    "API module '$dir' must not declare a JPMS 'provides' directive in module-info.java"
                )
            }
        }
        if (!metaInfServicesFiles.isEmpty) {
            val names = metaInfServicesFiles.files.map(File::getName).sorted().joinToString(", ")
            violations.add(
                "API module '$dir' must not ship META-INF/services registrations ($names)"
            )
        }
        checkNoRunnerOrStarterTestDeps(dir, violations)
    }

    /**
     * A tool that works for specifications glued in any language (the CLI and its MCP server) may know Gherkin and
     * the interchange formats only: whatever needs a host language reaches it as interchange data from a producer.
     */
    private fun verifyLanguageNeutralTool(dir: String, violations: MutableList<String>) {
        (mainProjectDeps.get() + testProjectDeps.get()).forEach { (config, targets) ->
            targets.forEach { target ->
                if (target !in LANGUAGE_NEUTRAL_DEPS && !target.startsWith("gherkin/dialects/")) {
                    violations.add(
                        "Language-neutral tool '$dir' may depend only on Gherkin and interchange modules in '$config'," +
                            " found '$target': let a producer ship what it needs as interchange data"
                    )
                }
            }
        }
    }

    private fun verifyDomainImpl(dir: String, violations: MutableList<String>) {
        val ownDomain = topLevelDomain(dir)
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                val sameDomainImpl = targetLayer == Layer.DOMAIN_IMPL && topLevelDomain(target) == ownDomain
                if (targetLayer != Layer.API && !sameDomainImpl) {
                    violations.add(
                        "Domain implementation '$dir' may only depend on API modules or '$ownDomain/*' implementations in '$config', found '$target' ($targetLayer)"
                    )
                }
            }
        }
        checkNoRunnerOrStarterTestDeps(dir, violations)
    }

    private fun verifyCoreImpl(violations: MutableList<String>) {
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                val allowedGherkin = targetLayer == Layer.DOMAIN_IMPL && topLevelDomain(target) == "gherkin"
                val allowedCore = targetLayer == Layer.CORE_IMPL
                if (targetLayer != Layer.API && !allowedGherkin && !allowedCore) {
                    violations.add(
                        "Core implementation may not depend on '$target' ($targetLayer) in '$config'"
                    )
                }
            }
        }
    }

    private fun verifyProcessor(dir: String, violations: MutableList<String>) {
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                val allowedGherkin = targetLayer == Layer.DOMAIN_IMPL && topLevelDomain(target) == "gherkin"
                val allowedCoreOrProcessor = targetLayer == Layer.CORE_IMPL || targetLayer == Layer.PROCESSOR
                if (targetLayer != Layer.API && !allowedGherkin && !allowedCoreOrProcessor) {
                    violations.add(
                        "Processor module may not depend on '$target' ($targetLayer) in '$config'"
                    )
                }
            }
        }
        checkNoRunnerOrStarterTestDeps(dir, violations)
    }

    private fun verifyRunner(violations: MutableList<String>) {
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                val allowedGherkin = targetLayer == Layer.DOMAIN_IMPL && topLevelDomain(target) == "gherkin"
                val allowedCoreOrRunner = targetLayer == Layer.CORE_IMPL || targetLayer == Layer.RUNNER
                if (targetLayer != Layer.API && !allowedGherkin && !allowedCoreOrRunner) {
                    violations.add(
                        "Runner module may not depend on '$target' ($targetLayer) in '$config'"
                    )
                }
            }
        }
    }

    private fun verifyStarter(dir: String, violations: MutableList<String>) {
        mainProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                if (targetLayer == Layer.STARTER && target != dir) {
                    val base = target.removeSuffix("-core")
                    val isMatchingCore = target.endsWith("-core")
                        && !dir.endsWith("-core")
                        && (dir == base || dir.startsWith("$base-"))
                    if (!isMatchingCore) {
                        violations.add(
                            "Starter module '$dir' must not depend on another starter '$target' in '$config'"
                        )
                    }
                } else if (target.startsWith("editors/") || target.startsWith("integration-tests/")) {
                    violations.add(
                        "Starter module '$dir' must not depend on '$target' in '$config'"
                    )
                }
            }
        }
    }

    private fun checkNoRunnerOrStarterTestDeps(dir: String, violations: MutableList<String>) {
        testProjectDeps.get().forEach { (config, targets) ->
            targets.forEach { target ->
                val targetLayer = classify(target)
                if (targetLayer == Layer.RUNNER || targetLayer == Layer.STARTER) {
                    violations.add(
                        "Module '$dir' must not depend on '$target' ($targetLayer) in '$config'"
                    )
                }
            }
        }
    }

    companion object {
        private val ALLOWED_API_EXTERNAL_DEPS = setOf("org.jspecify:jspecify")
        private val LANGUAGE_NEUTRAL_TOOLS = setOf("cli")
        private val LANGUAGE_NEUTRAL_DEPS = setOf(
            "gherkin/model",
            "gherkin/api",
            "gherkin/syntax",
            "gherkin/core",
            "interchange"
        )
        private val BLOCK_COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        private val LINE_COMMENT = Regex("//[^\\r\\n]*")
        private val PROVIDES_DIRECTIVE = Regex("\\bprovides\\s+")

        fun classify(relativeDir: String): Layer {
            val normalized = relativeDir.trim('/')
            if (normalized in LANGUAGE_NEUTRAL_TOOLS) {
                return Layer.LANGUAGE_NEUTRAL_TOOL
            }
            if (normalized == "interchange") {
                // the interchange formats are a contract like an API: no dependency beyond other contracts
                return Layer.API
            }
            if (normalized.endsWith("/api") || normalized.endsWith("-api") || normalized.endsWith("/model")) {
                return Layer.API
            }
            if (normalized == "indexer" || normalized.startsWith("indexer/") ||
                normalized == "cucumber" || normalized.startsWith("cucumber/")
            ) {
                return Layer.PROCESSOR
            }
            if (normalized.startsWith("runners/")) {
                return Layer.RUNNER
            }
            if (normalized.startsWith("starters/")) {
                return Layer.STARTER
            }
            if (normalized == "core/runtime" || normalized == "core/glue-rules") {
                return Layer.CORE_IMPL
            }
            val domain = topLevelDomain(normalized)
            if (domain in setOf("config", "injection", "reporting", "gherkin") &&
                normalized != "gherkin/wasm-integration-test"
            ) {
                return Layer.DOMAIN_IMPL
            }
            return Layer.OTHER
        }

        private fun topLevelDomain(relativeDir: String): String =
            relativeDir.substringBefore('/')

        private fun stripComments(source: String): String =
            LINE_COMMENT.replace(BLOCK_COMMENT.replace(source, " "), "")
    }
}
