import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class VerifyModuleBoundariesTaskTest {

    @Test
    fun `classifies module directories into expected architectural layers`() {
        assertEquals(VerifyModuleBoundariesTask.Layer.API, VerifyModuleBoundariesTask.classify("config/api"))
        assertEquals(VerifyModuleBoundariesTask.Layer.API, VerifyModuleBoundariesTask.classify("core/platform-api"))
        assertEquals(VerifyModuleBoundariesTask.Layer.API, VerifyModuleBoundariesTask.classify("core/indexer-api"))
        assertEquals(VerifyModuleBoundariesTask.Layer.API, VerifyModuleBoundariesTask.classify("gherkin/model"))
        assertEquals(VerifyModuleBoundariesTask.Layer.DOMAIN_IMPL, VerifyModuleBoundariesTask.classify("injection/guice"))
        assertEquals(VerifyModuleBoundariesTask.Layer.DOMAIN_IMPL, VerifyModuleBoundariesTask.classify("reporting/console"))
        assertEquals(VerifyModuleBoundariesTask.Layer.CORE_IMPL, VerifyModuleBoundariesTask.classify("core/runtime"))
        assertEquals(VerifyModuleBoundariesTask.Layer.API, VerifyModuleBoundariesTask.classify("core/glue-model-api"))
        assertEquals(VerifyModuleBoundariesTask.Layer.CORE_IMPL, VerifyModuleBoundariesTask.classify("core/glue-rules"))
        assertEquals(VerifyModuleBoundariesTask.Layer.PROCESSOR, VerifyModuleBoundariesTask.classify("indexer"))
        assertEquals(VerifyModuleBoundariesTask.Layer.PROCESSOR, VerifyModuleBoundariesTask.classify("cucumber"))
        assertEquals(VerifyModuleBoundariesTask.Layer.PROCESSOR, VerifyModuleBoundariesTask.classify("cucumber/dialect"))
        assertEquals(VerifyModuleBoundariesTask.Layer.RUNNER, VerifyModuleBoundariesTask.classify("runners/core"))
        assertEquals(VerifyModuleBoundariesTask.Layer.STARTER, VerifyModuleBoundariesTask.classify("starters/standalone"))
        assertEquals(VerifyModuleBoundariesTask.Layer.OTHER, VerifyModuleBoundariesTask.classify("gherkin/wasm-integration-test"))
    }

    @Test
    fun `allows valid API module with jspecify and comment mentioning provides`(@TempDir tempDir: Path) {
        val moduleInfo = tempDir.resolve("module-info.java")
        Files.writeString(
            moduleInfo,
            """
            /**
             * Contract module that provides interfaces only.
             * // provides Nothing here
             */
            module io.pickleflow.config.api {
                requires transitive org.jspecify;
                exports io.pickleflow.config.api;
            }
            """.trimIndent()
        )
        val task = createTask(
            tempDir,
            ":pickleflow-reporting-api",
            "reporting/api",
            mainProjectDeps = mapOf("api" to listOf("core/platform-api", "config/api")),
            mainExternalDeps = mapOf("api" to listOf("org.jspecify:jspecify")),
            testProjectDeps = mapOf("testImplementation" to listOf("gherkin/model")),
            moduleInfo = moduleInfo
        )
        task.verify()
    }

    @Test
    fun `rejects API module violations across deps external deps provides services and tests`(@TempDir tempDir: Path) {
        val moduleInfo = tempDir.resolve("module-info.java")
        Files.writeString(
            moduleInfo,
            "module io.pickleflow.bad.api { provides io.pickleflow.Foo with io.pickleflow.Bar; }"
        )
        val serviceFile = tempDir.resolve("META-INF/services/io.pickleflow.Foo")
        Files.createDirectories(serviceFile.parent)
        Files.writeString(serviceFile, "io.pickleflow.Bar\n")

        val task = createTask(
            tempDir,
            ":pickleflow-reporting-api",
            "reporting/api",
            mainProjectDeps = mapOf("api" to listOf("runners/core")),
            mainExternalDeps = mapOf("compileOnly" to listOf("io.avaje:avaje-spi-service")),
            testProjectDeps = mapOf("testImplementation" to listOf("runners/core")),
            moduleInfo = moduleInfo,
            serviceFiles = listOf(serviceFile)
        )

        val ex = assertThrows(GradleException::class.java) { task.verify() }
        assertTrue(ex.message!!.contains("must only depend on API modules"))
        assertTrue(ex.message!!.contains("external dependency 'io.avaje:avaje-spi-service'"))
        assertTrue(ex.message!!.contains("JPMS 'provides' directive"))
        assertTrue(ex.message!!.contains("META-INF/services"))
        assertTrue(ex.message!!.contains("must not depend on 'runners/core' (RUNNER) in 'testImplementation'"))
    }

    @Test
    fun `enforces domain implementation core runner and starter boundaries`(@TempDir tempDir: Path) {
        // Valid domain impl (same-domain + API)
        createTask(
            tempDir,
            ":pickleflow-gherkin",
            "gherkin/core",
            mainProjectDeps = mapOf("api" to listOf("gherkin/api", "gherkin/syntax"))
        ).verify()

        // Domain impl depending on runners/core or sibling domain impl fails
        val badDomain = createTask(
            tempDir,
            ":pickleflow-injection-guice",
            "injection/guice",
            mainProjectDeps = mapOf(
                "compileOnly" to listOf("runners/core"),
                "implementation" to listOf("config/spring")
            ),
            testProjectDeps = mapOf("testImplementation" to listOf("starters/standalone"))
        )
        val domainEx = assertThrows(GradleException::class.java) { badDomain.verify() }
        assertTrue(domainEx.message!!.contains("runners/core"))
        assertTrue(domainEx.message!!.contains("config/spring"))
        assertTrue(domainEx.message!!.contains("starters/standalone"))

        // Core impl cannot depend on concrete domain impls, processors, or runners
        val badCore = createTask(
            tempDir,
            ":pickleflow-runtime",
            "core/runtime",
            mainProjectDeps = mapOf("implementation" to listOf("injection/guice", "indexer", "runners/core"))
        )
        val coreEx = assertThrows(GradleException::class.java) { badCore.verify() }
        assertTrue(coreEx.message!!.contains("injection/guice"))
        assertTrue(coreEx.message!!.contains("indexer"))
        assertTrue(coreEx.message!!.contains("runners/core"))

        // Valid indexers / bytecode glue sources
        createTask(
            tempDir,
            ":pickleflow-indexer",
            "indexer",
            mainProjectDeps = mapOf("implementation" to listOf("core/indexer-api", "core/runtime", "gherkin/core"))
        ).verify()
        createTask(
            tempDir,
            ":pickleflow-cucumber",
            "cucumber",
            mainProjectDeps = mapOf("implementation" to listOf("core/indexer-api", "indexer"))
        ).verify()

        // Indexer cannot depend on unrelated domain impls, runners, or starters
        val badProcessor = createTask(
            tempDir,
            ":pickleflow-indexer",
            "indexer",
            mainProjectDeps = mapOf("implementation" to listOf("reporting/console", "runners/core")),
            testProjectDeps = mapOf("testImplementation" to listOf("starters/standalone"))
        )
        val processorEx = assertThrows(GradleException::class.java) { badProcessor.verify() }
        assertTrue(processorEx.message!!.contains("reporting/console"))
        assertTrue(processorEx.message!!.contains("runners/core"))
        assertTrue(processorEx.message!!.contains("starters/standalone"))

        // Runner cannot depend on concrete domain impls or starters
        val badRunner = createTask(
            tempDir,
            ":pickleflow-runner-core",
            "runners/core",
            mainProjectDeps = mapOf("implementation" to listOf("reporting/console", "starters/standalone"))
        )
        val runnerEx = assertThrows(GradleException::class.java) { badRunner.verify() }
        assertTrue(runnerEx.message!!.contains("reporting/console"))
        assertTrue(runnerEx.message!!.contains("starters/standalone"))

        // Valid runner
        createTask(
            tempDir,
            ":pickleflow-runner-core",
            "runners/core",
            mainProjectDeps = mapOf("api" to listOf("core/runtime", "reporting/api", "gherkin/core"))
        ).verify()

        // Starter cannot depend on another starter or integration-tests/editors
        val badStarter = createTask(
            tempDir,
            ":pickleflow-starter-standalone",
            "starters/standalone",
            mainProjectDeps = mapOf("api" to listOf("starters/spring-boot", "editors/intellij/java"))
        )
        val starterEx = assertThrows(GradleException::class.java) { badStarter.verify() }
        assertTrue(starterEx.message!!.contains("starters/spring-boot"))
        assertTrue(starterEx.message!!.contains("editors/intellij/java"))

        // Starter may depend on its own matching *-core module, but not another starter's core
        createTask(
            tempDir,
            ":pickleflow-starter-standalone-testng",
            "starters/standalone-testng",
            mainProjectDeps = mapOf("api" to listOf("starters/standalone-core"))
        ).verify()
        val wrongCore = createTask(
            tempDir,
            ":pickleflow-starter-standalone-testng",
            "starters/standalone-testng",
            mainProjectDeps = mapOf("api" to listOf("starters/spring-boot-core"))
        )
        assertThrows(GradleException::class.java) { wrongCore.verify() }
    }

    private fun createTask(
        tempDir: Path,
        projectPath: String,
        relativeDir: String,
        mainProjectDeps: Map<String, List<String>> = emptyMap(),
        mainExternalDeps: Map<String, List<String>> = emptyMap(),
        testProjectDeps: Map<String, List<String>> = emptyMap(),
        moduleInfo: Path? = null,
        serviceFiles: List<Path> = emptyList()
    ): VerifyModuleBoundariesTask {
        val project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build()
        return project.tasks.register("verifyTest", VerifyModuleBoundariesTask::class.java).get().apply {
            this.projectPath.set(projectPath)
            this.relativeDir.set(relativeDir)
            this.mainProjectDeps.set(mainProjectDeps)
            this.mainExternalDeps.set(mainExternalDeps)
            this.testProjectDeps.set(testProjectDeps)
            if (moduleInfo != null) {
                this.moduleInfoFiles.from(moduleInfo.toFile())
            }
            if (serviceFiles.isNotEmpty()) {
                this.metaInfServicesFiles.from(serviceFiles.map(Path::toFile))
            }
        }
    }
}
