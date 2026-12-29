import org.gradle.api.GradleException
import org.gradle.api.tasks.SourceSetContainer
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
        "jvm/config/api" to "CONTRACT",
        "jvm/config/spring" to "ADAPTER",
        "jvm/platform/api" to "CONTRACT",
        "jvm/indexer/api" to "CONTRACT",
        "jvm/platform/runtime" to "LIBRARY",
        "jvm/glue/tck" to "TEST_KIT",
        "jvm/indexer/core" to "LIBRARY",
        "jvm/injection/guice" to "ADAPTER",
        "jvm/reporting/api" to "CONTRACT",
        "jvm/reporting/console" to "ADAPTER",
        "jvm/runner/core" to "RUNNER",
        "jvm/starter/standalone/core" to "STARTER",
        "jvm/starter/standalone/junit5" to "STARTER",
        "jvm/starter/standalone/testng" to "STARTER",
        "jvm/starter/spring-boot/junit5" to "STARTER",
        "jvm/starter/spring-boot/core" to "STARTER",
        "jvm/tools/intellij-java" to "TOOL",
        "tools/cli" to "TOOL",
        "jvm/integration-tests/execution" to "INTEGRATION_TEST",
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
        val core = "jvm/starter/standalone/core"
        assertTrue(VerifyModuleBoundariesTask.isOwnStackCore("jvm/starter/standalone/testng", core))
        assertTrue(VerifyModuleBoundariesTask.isOwnStackCore("jvm/starter/standalone/junit5", core))
        assertFalse(
            VerifyModuleBoundariesTask.isOwnStackCore("jvm/starter/standalone/junit5", "jvm/starter/spring-boot/core")
        )
        assertFalse(VerifyModuleBoundariesTask.isOwnStackCore(core, core))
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
            module io.github.pickleflow.config.api {
                requires transitive org.jspecify;
                exports io.github.pickleflow.config.api;
            }
            """.trimIndent()
        )
        createTask(
            tempDir,
            "jvm/reporting/api",
            mainProjectDeps = mapOf("api" to listOf("jvm/platform/api", "jvm/config/api")),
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
            "module io.github.pickleflow.bad.api { provides io.github.pickleflow.Foo with io.github.pickleflow.Bar; }"
        )
        val serviceFile = tempDir.resolve("META-INF/services/io.github.pickleflow.Foo")
        Files.createDirectories(serviceFile.parent)
        Files.writeString(serviceFile, "io.github.pickleflow.Bar\n")

        val task = createTask(
            tempDir,
            "jvm/reporting/api",
            mainProjectDeps = mapOf("api" to listOf("jvm/runner/core", "gherkin/core")),
            mainExternalDeps = mapOf("compileOnly" to listOf("io.avaje:avaje-spi-service")),
            testProjectDeps = mapOf("testImplementation" to listOf("jvm/runner/core")),
            moduleInfo = moduleInfo,
            serviceFiles = listOf(serviceFile)
        )

        val message = assertThrows(GradleException::class.java) { task.verify() }.message!!
        assertTrue(message.contains("may not depend on 'jvm/runner/core' (RUNNER) in 'api'"))
        assertTrue(message.contains("may not depend on 'gherkin/core' (LIBRARY) in 'api'"))
        assertTrue(message.contains("external dependency 'io.avaje:avaje-spi-service'"))
        assertTrue(message.contains("JPMS 'provides' directive"))
        assertTrue(message.contains("META-INF/services"))
        assertTrue(message.contains("must not depend on 'jvm/runner/core' (RUNNER) in 'testImplementation'"))
    }

    @Test
    fun `a module keeps its internal packages unexported`(@TempDir tempDir: Path) {
        val moduleInfo = tempDir.resolve("module-info.java")
        Files.writeString(
            moduleInfo,
            """
            /** Exports its API; exports io.github.pickleflow.platform.runtime.internal stays out, as here. */
            module io.github.pickleflow.platform.runtime {
                exports io.github.pickleflow.platform.runtime;
                exports io.github.pickleflow.platform.runtime.internals;
            }
            """.trimIndent()
        )
        createTask(tempDir, "jvm/platform/runtime", moduleInfo = moduleInfo).verify()

        Files.writeString(
            moduleInfo,
            """
            module io.github.pickleflow.platform.runtime {
                exports io.github.pickleflow.platform.runtime;
                exports io.github.pickleflow.platform.runtime.internal;
                exports io.github.pickleflow.platform.runtime.internal.tree to io.github.pickleflow.indexer;
            }
            """.trimIndent()
        )
        val message = assertThrows(GradleException::class.java) {
            createTask(tempDir, "jvm/platform/runtime", moduleInfo = moduleInfo).verify()
        }.message!!
        assertTrue(message.contains("must not export its internal package 'io.github.pickleflow.platform.runtime.internal'"))
        assertTrue(message.contains("internal package 'io.github.pickleflow.platform.runtime.internal.tree'"))
        assertFalse(message.contains("'io.github.pickleflow.platform.runtime' in"))
    }

    @Test
    fun `libraries build on contracts and libraries`(@TempDir tempDir: Path) {
        createTask(
            tempDir,
            "jvm/indexer/core",
            mainProjectDeps = mapOf("implementation" to listOf("jvm/indexer/api", "jvm/platform/runtime", "gherkin/core")),
            testProjectDeps = mapOf("testImplementation" to listOf("jvm/glue/tck"))
        ).verify()

        val bad = createTask(
            tempDir,
            "jvm/platform/runtime",
            mainProjectDeps = mapOf("implementation" to listOf("jvm/injection/guice", "jvm/runner/core")),
            testProjectDeps = mapOf("testImplementation" to listOf("jvm/starter/standalone/junit5"))
        )
        val message = assertThrows(GradleException::class.java) { bad.verify() }.message!!
        assertTrue(message.contains("'jvm/injection/guice' (ADAPTER)"))
        assertTrue(message.contains("'jvm/runner/core' (RUNNER)"))
        assertTrue(message.contains("'jvm/starter/standalone/junit5' (STARTER)"))
    }

    @Test
    fun `adapters implement contracts only`(@TempDir tempDir: Path) {
        createTask(tempDir, "jvm/reporting/console", mainProjectDeps = mapOf("api" to listOf("jvm/reporting/api"))).verify()

        val bad = createTask(
            tempDir,
            "jvm/injection/guice",
            mainProjectDeps = mapOf("compileOnly" to listOf("jvm/runner/core"), "implementation" to listOf("jvm/config/spring"))
        )
        val message = assertThrows(GradleException::class.java) { bad.verify() }.message!!
        assertTrue(message.contains("jvm/runner/core"))
        assertTrue(message.contains("jvm/config/spring"))
    }

    @Test
    fun `runners starters and tools sit above the libraries`(@TempDir tempDir: Path) {
        createTask(
            tempDir,
            "jvm/runner/core",
            mainProjectDeps = mapOf("api" to listOf("jvm/platform/runtime", "jvm/reporting/api", "gherkin/core"))
        ).verify()
        val badRunner = createTask(
            tempDir,
            "jvm/runner/core",
            mainProjectDeps = mapOf("implementation" to listOf("jvm/reporting/console", "jvm/starter/standalone/junit5"))
        )
        val runnerMessage = assertThrows(GradleException::class.java) { badRunner.verify() }.message!!
        assertTrue(runnerMessage.contains("jvm/reporting/console"))
        assertTrue(runnerMessage.contains("jvm/starter/standalone/junit5"))

        createTask(
            tempDir,
            "jvm/starter/standalone/testng",
            mainProjectDeps = mapOf("api" to listOf("jvm/starter/standalone/core", "jvm/reporting/console", "jvm/runner/core"))
        ).verify()
        val badStarter = createTask(
            tempDir,
            "jvm/starter/standalone/junit5",
            mainProjectDeps = mapOf(
                "api" to listOf("jvm/starter/spring-boot/junit5", "jvm/starter/spring-boot/core", "jvm/tools/intellij-java")
            )
        )
        val starterMessage = assertThrows(GradleException::class.java) { badStarter.verify() }.message!!
        assertTrue(starterMessage.contains("'jvm/starter/spring-boot/junit5' (STARTER)"))
        assertTrue(starterMessage.contains("'jvm/starter/spring-boot/core' (STARTER)"))
        assertTrue(starterMessage.contains("'jvm/tools/intellij-java' (TOOL)"))

        val badTool = createTask(
            tempDir,
            "jvm/tools/intellij-java",
            mainProjectDeps = mapOf("implementation" to listOf("jvm/integration-tests/execution", "jvm/glue/tck"))
        )
        val toolMessage = assertThrows(GradleException::class.java) { badTool.verify() }.message!!
        assertTrue(toolMessage.contains("jvm/integration-tests/execution"))
        assertTrue(toolMessage.contains("jvm/glue/tck"))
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
    fun `a language-neutral tool reaches a host only through interchange data`(@TempDir tempDir: Path) {
        createTask(
            tempDir,
            "tools/cli",
            mainProjectDeps = mapOf("implementation" to listOf("gherkin/core", "interchange"))
        ).verify()
        val bad = createTask(tempDir, "tools/cli", mainProjectDeps = mapOf("implementation" to listOf("jvm/platform/runtime")))
        val message = assertThrows(GradleException::class.java) { bad.verify() }.message!!
        assertTrue(message.contains("Language-neutral module 'tools/cli' may not depend on 'jvm/platform/runtime'"))
    }

    @Test
    fun `every source set besides main is held to the test rules`(@TempDir tempDir: Path) {
        val project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build()
        project.plugins.apply("java-library")
        project.plugins.apply("java-test-fixtures")
        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        sourceSets.create("integrationTest")

        val configs = VerifyModuleBoundariesTask.testSideConfigurations(sourceSets, project.configurations)

        assertEquals(
            listOf(
                "testImplementation", "testCompileOnly", "testRuntimeOnly",
                "testFixturesApi", "testFixturesImplementation", "testFixturesCompileOnlyApi",
                "testFixturesCompileOnly", "testFixturesRuntimeOnly",
                "integrationTestImplementation", "integrationTestCompileOnly", "integrationTestRuntimeOnly"
            ).sorted(),
            configs.sorted()
        )
        assertTrue(configs.none { it == "implementation" || it == "api" })

        val fixturesOnRunner = createTask(
            tempDir.resolve("fixtures"),
            "jvm/config/api",
            testProjectDeps = mapOf("testFixturesImplementation" to listOf("jvm/runner/core"))
        )
        val message = assertThrows(GradleException::class.java) { fixturesOnRunner.verify() }.message!!
        assertTrue(message.contains("must not depend on 'jvm/runner/core' (RUNNER) in 'testFixturesImplementation'"))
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
