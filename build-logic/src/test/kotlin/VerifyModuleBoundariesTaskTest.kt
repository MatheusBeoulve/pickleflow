import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class VerifyModuleBoundariesTaskTest {

    private val layers: Map<String, String> = mapOf(
        "gherkin/model" to "CONTRACT",
        "gherkin/api" to "CONTRACT",
        "gherkin/syntax" to "LIBRARY",
        "gherkin/core" to "LIBRARY",
        "interchange" to "CONTRACT",
        "config/api" to "CONTRACT",
        "config/spring" to "ADAPTER",
        "core/platform-api" to "CONTRACT",
        "core/indexer-api" to "CONTRACT",
        "core/runtime" to "LIBRARY",
        "core/glue-tck" to "TEST_KIT",
        "indexer" to "LIBRARY",
        "injection/guice" to "ADAPTER",
        "reporting/api" to "CONTRACT",
        "reporting/console" to "ADAPTER",
        "runners/core" to "RUNNER",
        "starters/standalone-core" to "STARTER",
        "starters/standalone" to "STARTER",
        "starters/standalone-testng" to "STARTER",
        "starters/spring-boot" to "STARTER",
        "starters/spring-boot-core" to "STARTER",
        "editors/intellij/java" to "TOOL",
        "cli" to "TOOL",
        "integration-tests/execution" to "INTEGRATION_TEST",
        "jvm/glue/rules" to "LIBRARY",
        "js/glue/rules" to "LIBRARY"
    )

    @Test
    fun `names the host a module knows by its top folder`() {
        assertEquals("jvm", VerifyModuleBoundariesTask.hostOf("jvm/platform/api"))
        assertEquals(VerifyModuleBoundariesTask.NEUTRAL, VerifyModuleBoundariesTask.hostOf("gherkin/core"))
        assertEquals(VerifyModuleBoundariesTask.NEUTRAL, VerifyModuleBoundariesTask.hostOf("interchange"))
    }

    @Test
    fun `a starter builds on its own stack core only`() {
        assertTrue(VerifyModuleBoundariesTask.isOwnStackCore("starters/standalone-testng", "starters/standalone-core"))
        assertTrue(VerifyModuleBoundariesTask.isOwnStackCore("starters/standalone", "starters/standalone-core"))
        assertFalse(VerifyModuleBoundariesTask.isOwnStackCore("starters/standalone", "starters/spring-boot-core"))
        assertFalse(VerifyModuleBoundariesTask.isOwnStackCore("starters/standalone-core", "starters/standalone-core"))
    }

    @Test
    fun `allows a contract with jspecify and a comment mentioning provides`(@TempDir tempDir: Path) {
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
        createTask(
            tempDir,
            "reporting/api",
            mainProjectDeps = mapOf("api" to listOf("core/platform-api", "config/api")),
            mainExternalDeps = mapOf("api" to listOf("org.jspecify:jspecify")),
            testProjectDeps = mapOf("testImplementation" to listOf("gherkin/model")),
            moduleInfo = moduleInfo
        ).verify()
    }

    @Test
    fun `rejects contract violations across deps external deps provides services and tests`(@TempDir tempDir: Path) {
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
            "reporting/api",
            mainProjectDeps = mapOf("api" to listOf("runners/core", "gherkin/core")),
            mainExternalDeps = mapOf("compileOnly" to listOf("io.avaje:avaje-spi-service")),
            testProjectDeps = mapOf("testImplementation" to listOf("runners/core")),
            moduleInfo = moduleInfo,
            serviceFiles = listOf(serviceFile)
        )

        val message = assertThrows(GradleException::class.java) { task.verify() }.message!!
        assertTrue(message.contains("may not depend on 'runners/core' (RUNNER) in 'api'"))
        assertTrue(message.contains("may not depend on 'gherkin/core' (LIBRARY) in 'api'"))
        assertTrue(message.contains("external dependency 'io.avaje:avaje-spi-service'"))
        assertTrue(message.contains("JPMS 'provides' directive"))
        assertTrue(message.contains("META-INF/services"))
        assertTrue(message.contains("must not depend on 'runners/core' (RUNNER) in 'testImplementation'"))
    }

    @Test
    fun `libraries build on contracts and libraries`(@TempDir tempDir: Path) {
        createTask(
            tempDir,
            "indexer",
            mainProjectDeps = mapOf("implementation" to listOf("core/indexer-api", "core/runtime", "gherkin/core")),
            testProjectDeps = mapOf("testImplementation" to listOf("core/glue-tck"))
        ).verify()

        val bad = createTask(
            tempDir,
            "core/runtime",
            mainProjectDeps = mapOf("implementation" to listOf("injection/guice", "runners/core")),
            testProjectDeps = mapOf("testImplementation" to listOf("starters/standalone"))
        )
        val message = assertThrows(GradleException::class.java) { bad.verify() }.message!!
        assertTrue(message.contains("'injection/guice' (ADAPTER)"))
        assertTrue(message.contains("'runners/core' (RUNNER)"))
        assertTrue(message.contains("'starters/standalone' (STARTER)"))
    }

    @Test
    fun `adapters implement contracts only`(@TempDir tempDir: Path) {
        createTask(tempDir, "reporting/console", mainProjectDeps = mapOf("api" to listOf("reporting/api"))).verify()

        val bad = createTask(
            tempDir,
            "injection/guice",
            mainProjectDeps = mapOf("compileOnly" to listOf("runners/core"), "implementation" to listOf("config/spring"))
        )
        val message = assertThrows(GradleException::class.java) { bad.verify() }.message!!
        assertTrue(message.contains("runners/core"))
        assertTrue(message.contains("config/spring"))
    }

    @Test
    fun `runners starters and tools sit above the libraries`(@TempDir tempDir: Path) {
        createTask(
            tempDir,
            "runners/core",
            mainProjectDeps = mapOf("api" to listOf("core/runtime", "reporting/api", "gherkin/core"))
        ).verify()
        val badRunner = createTask(
            tempDir,
            "runners/core",
            mainProjectDeps = mapOf("implementation" to listOf("reporting/console", "starters/standalone"))
        )
        val runnerMessage = assertThrows(GradleException::class.java) { badRunner.verify() }.message!!
        assertTrue(runnerMessage.contains("reporting/console"))
        assertTrue(runnerMessage.contains("starters/standalone"))

        createTask(
            tempDir,
            "starters/standalone-testng",
            mainProjectDeps = mapOf("api" to listOf("starters/standalone-core", "reporting/console", "runners/core"))
        ).verify()
        val badStarter = createTask(
            tempDir,
            "starters/standalone",
            mainProjectDeps = mapOf(
                "api" to listOf("starters/spring-boot", "starters/spring-boot-core", "editors/intellij/java")
            )
        )
        val starterMessage = assertThrows(GradleException::class.java) { badStarter.verify() }.message!!
        assertTrue(starterMessage.contains("'starters/spring-boot' (STARTER)"))
        assertTrue(starterMessage.contains("'starters/spring-boot-core' (STARTER)"))
        assertTrue(starterMessage.contains("'editors/intellij/java' (TOOL)"))

        val badTool = createTask(
            tempDir,
            "editors/intellij/java",
            mainProjectDeps = mapOf("implementation" to listOf("integration-tests/execution", "core/glue-tck"))
        )
        val toolMessage = assertThrows(GradleException::class.java) { badTool.verify() }.message!!
        assertTrue(toolMessage.contains("integration-tests/execution"))
        assertTrue(toolMessage.contains("core/glue-tck"))
    }

    @Test
    fun `language-neutral modules never depend on a host and hosts never on each other`(@TempDir tempDir: Path) {
        val neutral = createTask(
            tempDir,
            "gherkin/core",
            testProjectDeps = mapOf("testImplementation" to listOf("jvm/glue/rules"))
        )
        val neutralMessage = assertThrows(GradleException::class.java) { neutral.verify() }.message!!
        assertTrue(neutralMessage.contains("Language-neutral module 'gherkin/core' may not depend on 'jvm/glue/rules'"))

        createTask(
            tempDir,
            "jvm/glue/rules",
            mainProjectDeps = mapOf("api" to listOf("gherkin/core"))
        ).verify()
        val crossHost = createTask(
            tempDir,
            "js/glue/rules",
            mainProjectDeps = mapOf("api" to listOf("jvm/glue/rules"))
        )
        assertThrows(GradleException::class.java) { crossHost.verify() }
    }

    @Test
    fun `the cli knows only gherkin and interchange`(@TempDir tempDir: Path) {
        createTask(tempDir, "cli", mainProjectDeps = mapOf("implementation" to listOf("gherkin/core", "interchange")))
            .verify()
        val bad = createTask(tempDir, "cli", mainProjectDeps = mapOf("implementation" to listOf("core/runtime")))
        assertThrows(GradleException::class.java) { bad.verify() }
    }

    @Test
    fun `a module without a declared layer fails`(@TempDir tempDir: Path) {
        val task = createTask(tempDir, "nowhere")
        val message = assertThrows(GradleException::class.java) { task.verify() }.message!!
        assertTrue(message.contains("declare it with module(...) in settings.gradle.kts"))
    }

    private fun createTask(
        tempDir: Path,
        relativeDir: String,
        mainProjectDeps: Map<String, List<String>> = emptyMap(),
        mainExternalDeps: Map<String, List<String>> = emptyMap(),
        testProjectDeps: Map<String, List<String>> = emptyMap(),
        moduleInfo: Path? = null,
        serviceFiles: List<Path> = emptyList()
    ): VerifyModuleBoundariesTask {
        val project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build()
        return project.tasks.register("verifyTest", VerifyModuleBoundariesTask::class.java).get().apply {
            this.projectPath.set(":" + relativeDir.replace('/', '-'))
            this.relativeDir.set(relativeDir)
            this.moduleLayers.set(layers)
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
