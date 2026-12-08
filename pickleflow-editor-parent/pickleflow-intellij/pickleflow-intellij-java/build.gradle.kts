import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.intellij.platform)
}

group = "io.pickleflow.editor"
description = "Live IntelliJ Java PSI integration for Extended Gherkin."

val apiJars = configurations.create("apiJars") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

sourceSets {
    create("integrationTest") {
        resources.srcDir(project(":pickleflow-it-fixtures").file("src/main/resources"))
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
        testFramework(TestFrameworkType.Plugin.Java)
    }

    compileOnly(project(":pickleflow-gherkin-syntax"))
    compileOnly(project(":pickleflow-gherkin-model"))
    compileOnly(project(":pickleflow-gherkin-api"))
    compileOnly(project(":pickleflow-expression-api"))
    implementation(project(":pickleflow-annotation-api"))
    implementation(project(":pickleflow-glue-annotation-api"))

    testImplementation(project(":pickleflow-gherkin-syntax"))
    testImplementation(project(":pickleflow-gherkin-model"))
    testImplementation(project(":pickleflow-gherkin-api"))
    testImplementation(project(":pickleflow-expression-api"))
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)

    apiJars(project(":pickleflow-gherkin-syntax"))
    apiJars(project(":pickleflow-gherkin-model"))
    apiJars(project(":pickleflow-gherkin-api"))
    apiJars(project(":pickleflow-expression-api"))
    apiJars(project(":pickleflow-annotation-api"))
    apiJars(project(":pickleflow-glue-annotation-api"))
    apiJars(project(":pickleflow-platform-api"))
    apiJars(project(":pickleflow-processor-api"))
    apiJars(project(":pickleflow-injection-api"))
    apiJars(project(":pickleflow-gherkin-dialect-es"))
    apiJars(project(":pickleflow-gherkin-dialect-pt"))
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
        id = "io.pickleflow.intellij.java"
        name = "PickleFlow for Java"
        version = project.version.toString()
        description = "Live IntelliJ Java PSI integration for Extended Gherkin: discovers uncompiled @Meta tags, @Step/@Given/@When/@Then definitions, @ParameterType, @DataTableType, @DocStringType, and provides Go to Definition."
        vendor {
            name = "PickleFlow"
            url = "https://github.com/pickleflow/pickleflow"
        }
        ideaVersion {
            sinceBuild = "243"
        }
    }
}

class PickleFlowApiJarsArgumentProvider(
    @get:Classpath val jars: FileCollection,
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
