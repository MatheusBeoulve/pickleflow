import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.GradleException
import org.gradle.api.Task
import org.gradle.api.artifacts.Configuration
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.intellij.platform)
}

description = "Live IntelliJ Java PSI integration for Extended Gherkin."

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

// Shipped as a runtime helper jar in lib/rt/ and appended to launched test JVMs so user projects need no extra dep.
val teamcityReporterJar: Configuration = configurations.create("teamcityReporterJar") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

sourceSets {
    create("integrationTest") {
        resources.srcDir(project(":pickleflow-it-fixture-sources").file("src/main/resources"))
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
    // The Gherkin plugin, which this one depends on, ships the shared jars (model, annotation-api, jspecify): a second
    // copy here would be a second class, which the IDE rejects as a loader constraint violation. Only the glue
    // annotations, which the Gherkin plugin knows nothing of, are this plugin's own.
    compileOnly(project(":pickleflow-annotation-api"))
    implementation(project(":pickleflow-glue-annotation-api")) {
        isTransitive = false
    }

    testImplementation(project(":pickleflow-gherkin-syntax"))
    testImplementation(project(":pickleflow-gherkin-model"))
    testImplementation(project(":pickleflow-gherkin-api"))
    testImplementation(project(":pickleflow-annotation-api"))
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)

    apiJars(project(":pickleflow-gherkin-syntax"))
    apiJars(project(":pickleflow-gherkin-model"))
    apiJars(project(":pickleflow-gherkin-api"))
    apiJars(project(":pickleflow-annotation-api"))
    apiJars(project(":pickleflow-glue-annotation-api"))
    apiJars(project(":pickleflow-platform-api"))
    apiJars(project(":pickleflow-processor-api"))
    apiJars(project(":pickleflow-injection-api"))
    apiJars(project(":pickleflow-gherkin-dialect-es"))
    apiJars(project(":pickleflow-gherkin-dialect-pt"))

    teamcityReporterJar(project(":pickleflow-reporting-teamcity"))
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

tasks.withType<PrepareSandboxTask>().configureEach {
    from(teamcityReporterJar) {
        into(pluginName.map { "$it/lib/rt" })
    }
}

tasks.named("check") {
    dependsOn(verifyNoJarSharedWithGherkinPlugin)
}

tasks.withType<JavaCompile>().configureEach {
    // IntelliJ Platform APIs use JetBrains @NotNull/@Nullable rather than JSpecify @NullMarked.
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.named<JavaCompile>("compileIntegrationTestJava").configure {
    options.compilerArgs.add("-Xlint:${pickleflow.testJavacLint.get()}")
    options.errorprone {
        disable("NullAway")
    }
}

// IntelliJ Platform's PathClassLoader test sandbox does not feed JaCoCo's offline test report meaningfully.
tasks.named("jacocoTestReport").configure {
    enabled = false
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        id = "io.pickleflow.java"
        name = "PickleFlow for Java"
        version = project.version.toString()
        description = "Live IntelliJ Java PSI integration for Extended Gherkin: discovers uncompiled @Meta tags, @Step/@Given/@When/@Then definitions, @ParameterType, @DataTableType, @DocStringType, and provides Go to Definition."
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
        // These packages are shipped by the sibling io.pickleflow.gherkin local plugin (not published on JetBrains
        // Marketplace), so Plugin Verifier must not flag references to them as unresolved classes.
        externalPrefixes.set(
            listOf(
                "io.pickleflow.annotation",
                "io.pickleflow.gherkin",
                "io.pickleflow.editor.intellij.gherkin"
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
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val executionItTestDir: File
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dpickleflow.api.jars=${jars.files.joinToString(File.pathSeparator) { it.absolutePath }}",
        "-Dpickleflow.execution.it.dir=${executionItTestDir.parentFile.parentFile.absolutePath}"
    )
}

intellijPlatformTesting.testIde.register("integrationTest") {
    task {
        val integrationTestSourceSet = sourceSets.getByName("integrationTest")
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath += integrationTestSourceSet.runtimeClasspath
        jvmArgumentProviders.add(
            PickleFlowApiJarsArgumentProvider(
                apiJars,
                project(":pickleflow-execution-it").file("src/test")
            )
        )
        useJUnitPlatform()
    }
}
