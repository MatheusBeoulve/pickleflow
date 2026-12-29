import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.GradleException
import org.gradle.api.Task
import org.gradle.api.artifacts.Configuration
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.intellij.platform)
}

description = "Live IntelliJ JVM (UAST) glue integration for Extended Gherkin."

pickleflow {
    // Legacy IntelliJ Platform public APIs that historically live in *.impl.* packages (not @ApiStatus.Internal).
    allowedThirdPartyImplTypes.addAll(
        "com.intellij.codeInsight.daemon.impl.quickfix.SafeDeleteFix",
        "com.intellij.psi.impl.PsiTreeChangeEventImpl"
    )
}

val apiJars: Configuration = configurations.create("apiJars") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

// Used solely by integrationTest to compile and execute a real standalone PickleFlow project end-to-end.
val integrationRunnerClasspath: Configuration = configurations.create("integrationRunnerClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val integrationIndexerClasspath: Configuration = configurations.create("integrationIndexerClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

// The libraries the glue contract's cases are written against, for the editor's run of the contract.
val glueContractLibraries: Configuration = configurations.create("glueContractLibraries") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

sourceSets {
    create("integrationTest") {
        resources.srcDir(project(":pickleflow-fixtures-it").file("src/main/resources"))
        compileClasspath += sourceSets.main.get().output + configurations.testCompileClasspath.get()
        runtimeClasspath += sourceSets.main.get().output + configurations.testRuntimeClasspath.get()
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity(providers.gradleProperty("platformVersion"))
        bundledPlugin("com.intellij.java")
        localPlugin(project(":pickleflow-intellij-gherkin"))
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
        testFramework(TestFrameworkType.Plugin.Java)
    }

    compileOnly(project(":pickleflow-gherkin-syntax"))
    compileOnly(project(":pickleflow-gherkin-model"))
    compileOnly(project(":pickleflow-gherkin-api"))
    // The Gherkin plugin, which this one depends on, ships the shared language-neutral jars (model, syntax, jspecify):
    // a second copy here would be a second class, which the IDE rejects as a loader constraint violation. What only
    // JVM glue needs (the annotation model, @Meta and the tag types read from it, the glue annotations) the Gherkin
    // plugin knows nothing of: those jars are this plugin's own.
    implementation(project(":pickleflow-annotation-api")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-gherkin-annotation-api")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-gherkin-tags")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-glue-annotation-api")) {
        isTransitive = false
    }
    // The shared JVM glue rules, read over this plugin's PSI backend, with the Cucumber dialect so Cucumber glue shows
    // up as the indexer reads it, and the interchange formats their problem codes are written in. The Gherkin model
    // and jspecify they need the Gherkin plugin ships, as above.
    implementation(project(":pickleflow-glue-rules")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-glue-model-api")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-compat-cucumber-glue")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-platform-api")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-injection-api")) {
        isTransitive = false
    }
    implementation(project(":pickleflow-interchange")) {
        isTransitive = false
    }

    testImplementation(project(":pickleflow-gherkin-syntax"))
    testImplementation(project(":pickleflow-gherkin-model"))
    testImplementation(project(":pickleflow-gherkin-api"))
    testImplementation(project(":pickleflow-annotation-api"))
    testImplementation(project(":pickleflow-gherkin-annotation-api"))
    testImplementation(libs.junit4)
    testImplementation(project(":pickleflow-glue-tck"))
    testRuntimeOnly(libs.junit.vintage.engine)

    apiJars(project(":pickleflow-gherkin-syntax"))
    apiJars(project(":pickleflow-gherkin-model"))
    apiJars(project(":pickleflow-gherkin-api"))
    apiJars(project(":pickleflow-annotation-api"))
    apiJars(project(":pickleflow-gherkin-annotation-api"))
    apiJars(project(":pickleflow-glue-annotation-api"))
    apiJars(project(":pickleflow-platform-api"))
    apiJars(project(":pickleflow-indexer-api"))
    apiJars(project(":pickleflow-injection-api"))
    apiJars(project(":pickleflow-gherkin-dialect-es"))
    apiJars(project(":pickleflow-gherkin-dialect-pt"))


    integrationRunnerClasspath(project(":pickleflow-starter-standalone-junit5"))
    integrationIndexerClasspath(project(":pickleflow-indexer"))

    glueContractLibraries(project(":pickleflow-glue-annotation-api"))
    glueContractLibraries(project(":pickleflow-annotation-api"))
    glueContractLibraries(project(":pickleflow-gherkin-annotation-api"))
    glueContractLibraries(project(":pickleflow-platform-api"))
    glueContractLibraries(project(":pickleflow-gherkin-model"))
    glueContractLibraries(platform(libs.cucumber.bom))
    glueContractLibraries(libs.cucumber.java)
    glueContractLibraries(libs.groovy)
}

configurations.named("runtimeClasspath") {
    exclude(group = "org.jspecify")
}

// Fails the build when this plugin would ship a jar the Gherkin plugin ships too.
val verifyNoJarSharedWithGherkinPlugin: TaskProvider<Task> = tasks.register("verifyNoJarSharedWithGherkinPlugin") {
    val own = tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }
    val gherkin = project(":pickleflow-intellij-gherkin").tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }
    inputs.file(own)
    inputs.file(gherkin)
    doLast {
        @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
        fun jars(zip: File) = zipTree(zip).files.map { it.name }.filter { it.endsWith(".jar") }.toSet()
        val shared = jars(own.get().asFile) intersect jars(gherkin.get().asFile)
        check(shared.isEmpty()) {
            "The Java plugin ships jars the Gherkin plugin it depends on ships too, which the IDE would load " +
                "twice: $shared"
        }
    }
}

tasks.named("check") {
    dependsOn(verifyNoJarSharedWithGherkinPlugin)
}

tasks.named<JavaCompile>("compileIntegrationTestJava").configure {
    options.compilerArgs.add("-Xlint:${pickleflow.testJavacLint.get()}")
    options.errorprone {
        disable("NullAway")
    }
}

// IntelliJ Platform's PathClassLoader defines the plugin's classes without a code source, which JaCoCo leaves out
// unless told to; the JDK's own classes are left out, as Gradle advises when it is.
tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// Measured by both suites, the unit tests and the IDE integration tests, which the convention runs first.
val coverageReport = tasks.named<JacocoReport>("jacocoTestReport") {
    executionData.setFrom(fileTree(layout.buildDirectory.dir("jacoco")) { include("*.exec") })
}

registerNewCodeCoverage(
    project,
    coverageReport.map { it.reports.xml.outputLocation.get().asFile },
    sourceSets.named("main").map { it.allJava.srcDirs }
)

intellijPlatform {
    buildSearchableOptions = false
    // Nullness is JSpecify's, checked by NullAway as the code compiles: no run-time @NotNull assertions.
    instrumentCode = false
    pluginConfiguration {
        id = "io.github.pickleflow.java"
        name = "PickleFlow: JVM"
        version = project.version.toString()
        description = """
            <p>
              Live JVM glue integration (Java, Kotlin, and Groovy via UAST) for
              <a href="https://matheusbeoulve.github.io/pickleflow/">PickleFlow</a> and
              <strong>Extended Gherkin</strong>. Connect your <code>.feature</code> files directly to
              uncompiled JVM glue code—including <strong>Cucumber-JVM</strong> (<code>io.cucumber.java</code>)
              glue—for instant feedback, navigation, and execution, no build required.
            </p>
            <p><b>Live Glue Discovery</b></p>
            <ul>
              <li>Discovers uncompiled <code>@Meta</code> tag schemas, <code>@Step</code> / <code>@Given</code> / <code>@When</code> / <code>@Then</code> step definitions, <code>@ParameterType</code>, <code>@DataTableType</code>, <code>@DocStringType</code>, hooks, and configurers (<code>@ConfiguredBy</code>) directly via UAST using PickleFlow's shared JVM glue rules</li>
              <li>Reads Cucumber-JVM step definitions and glue alongside native PickleFlow annotations</li>
              <li>Smart completion, highlighting, references, and inline quick documentation for step patterns and glue annotations</li>
            </ul>
            <p><b>Navigation, Code Vision &amp; Refactoring</b></p>
            <ul>
              <li>Go to Definition and Find Usages across feature files and JVM glue, including <code>@Meta</code> tag policy and implementation searches</li>
              <li>Gutter icons and Code Vision hints on step definitions, converters, <code>@Meta</code> tags/policies, hooks, and configurers showing matched steps, values, tags, and wrapped or configured scenarios</li>
              <li>Copy a missing step definition from a <code>.feature</code> file, written in the language of the module's glue, to paste where it belongs</li>
              <li>Quick fixes to broaden step keyword matching (<code>@Step</code>) and adjust <code>@Glue(visibility = ...)</code></li>
            </ul>
            <p><b>Inspections &amp; Test Execution</b></p>
            <ul>
              <li>6 glue-problem inspections backed by the shared JVM glue rules: step definitions, converters, hooks and observers, tag expressions and <code>@Where</code>, tag types, and glue declarations—plus unreachable <code>PACKAGE</code> glue in packages without features</li>
              <li>5 unused-glue inspections: unused step definitions, parameter types, table/DocString converters, hooks that wrap nothing, and configurers that configure nothing</li>
              <li>Failed-step inspection marking steps that failed in the last run of this session with their failure message</li>
              <li>Implicit usage support so IntelliJ does not falsely mark active glue methods as unused</li>
              <li>Dedicated <b>PickleFlow</b> run configuration and gutter run icons for features, rules, outlines, scenarios, <code>Examples</code>/rows, and tag queries—with live gutter test status and <i>Rerun Failed Scenarios</i></li>
              <li>Configurable execution and test tree settings (<b>Settings | Languages &amp; Frameworks | PickleFlow | JVM</b>): detail level (<i>Scenarios only</i>, <i>Steps</i>, or <i>Arounds and configurers</i>), default parallelism, and gutter run icons for <code>Examples</code> blocks and data rows</li>
            </ul>
            <p><b>Requirements</b></p>
            <p>
              Requires <b>PickleFlow: Gherkin</b>, the IntelliJ <b>Java</b> plugin, and IntelliJ Platform 2024.3 or later.
              Kotlin and Groovy glue are supported automatically when their plugins are enabled.
            </p>
            <p><b>Documentation &amp; Links</b></p>
            <ul>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/">PickleFlow Website &amp; Live Playground</a></li>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/extended-gherkin.html">Extended Gherkin Specification</a></li>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/cucumber-migration.html">Migrating from Cucumber-JVM</a></li>
              <li><a href="https://github.com/MatheusBeoulve/pickleflow">Source Code on GitHub</a> · <a href="https://github.com/MatheusBeoulve/pickleflow/issues">Issue Tracker</a></li>
            </ul>
        """.trimIndent()
        vendor {
            name = "PickleFlow"
            url = "https://github.com/MatheusBeoulve/pickleflow"
        }
        ideaVersion {
            sinceBuild = "243"
        }
    }
    // ./gradlew verifyPlugin checks the binary compatibility with these IDEs, which it downloads, so check leaves it out
    pluginVerification {
        // These packages are shipped by the sibling io.github.pickleflow.gherkin local plugin (not published on JetBrains
        // Marketplace), so Plugin Verifier must not flag references to them as unresolved classes. Only those: any
        // other PickleFlow class this plugin uses it ships itself, and the verifier is to report one it does not.
        externalPrefixes.set(
            listOf(
                "io.github.pickleflow.gherkin.api",
                "io.github.pickleflow.gherkin.dialect.classpath",
                "io.github.pickleflow.gherkin.model",
                "io.github.pickleflow.gherkin.syntax",
                "io.github.pickleflow.intellij.gherkin"
            )
        )
        ides {
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("verifierPlatformVersion"))
        }
    }
    signing {
        certificateChain = providers.environmentVariable("JETBRAINS_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JETBRAINS_PRIVATE_KEY")
        password = providers.environmentVariable("JETBRAINS_PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("JETBRAINS_PUBLISH_TOKEN")
        channels = listOf("default")
    }
}

tasks.named("publishPlugin").configure {
    doFirst {
        val ver = project.version.toString()
        if (ver.endsWith("-SNAPSHOT", ignoreCase = true)) {
            throw GradleException(
                "Refusing to publish SNAPSHOT IntelliJ plugin version '$ver' to JetBrains Marketplace."
            )
        }
    }
}

class PickleFlowApiJarsArgumentProvider(
    @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
    @get:Classpath val jars: FileCollection,
    @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
    @get:Classpath val runnerJars: FileCollection,
    @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
    @get:Classpath val indexerJars: FileCollection,
    @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val executionItTestDir: File,
    @Suppress("unused") // used by Gradle (@Classpath / @InputDirectory) or locally
    @get:Classpath val contractJars: FileCollection,
    @Suppress("unused") // used by Gradle (@Input)
    @get:Input
    val jdkHome: Provider<String>
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dpickleflow.api.jars=${jars.files.joinToString(File.pathSeparator) { it.absolutePath }}",
        "-Dpickleflow.runner.jars=${runnerJars.files.joinToString(File.pathSeparator) { it.absolutePath }}",
        "-Dpickleflow.indexer.jars=${indexerJars.files.joinToString(File.pathSeparator) { it.absolutePath }}",
        "-Dpickleflow.execution.it.dir=${executionItTestDir.parentFile.parentFile.absolutePath}",
        "-Dpickleflow.jdk.home=${jdkHome.get()}",
        "-Dpickleflow.glue.contract.jars=${contractJars.files.joinToString(File.pathSeparator) { it.absolutePath }}"
    )
}

intellijPlatformTesting.testIde.register("integrationTest") {
    // Glue written in the other JVM languages the indexer reads: the tests check what the editor sees of it. The
    // plugin declares no dependency on them: it reads their glue through UAST, which they provide.
    plugins {
        bundledPlugin("org.jetbrains.kotlin")
        bundledPlugin("org.intellij.groovy")
    }
    task {
        val integrationTestSourceSet = sourceSets.getByName("integrationTest")
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath += integrationTestSourceSet.runtimeClasspath
        val jdkHome = javaToolchains.compilerFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }.map { it.metadata.installationPath.asFile.absolutePath }
        jvmArgumentProviders.add(
            PickleFlowApiJarsArgumentProvider(
                apiJars,
                integrationRunnerClasspath,
                integrationIndexerClasspath,
                project(":pickleflow-execution-it").file("src/test"),
                glueContractLibraries,
                jdkHome
            )
        )
        useJUnitPlatform()
    }
}
