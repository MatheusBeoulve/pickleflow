import net.ltgt.gradle.errorprone.errorprone
import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.plugins.quality.Checkstyle
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.process.CommandLineArgumentProvider
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    java
    checkstyle
    jacoco
    id("net.ltgt.errorprone")
}

val libs = the<LibrariesForLibs>()

interface PickleFlowConventionsExtension {
    val javacLint: Property<String>
    val testJavacLint: Property<String>
    val allowedThirdPartyImplTypes: SetProperty<String>
}

val pickleflow = extensions.create<PickleFlowConventionsExtension>("pickleflow")
pickleflow.javacLint.convention("all,-processing")
pickleflow.testJavacLint.convention(pickleflow.javacLint.map { "$it,-missing-explicit-ctor" })
pickleflow.allowedThirdPartyImplTypes.convention(emptySet())

group = "io.github.pickleflow"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")
val projectVersion: String = providers.gradleProperty("projectVersion").getOrElse("0.1.0")
val failOnWarning: Boolean = providers.gradleProperty("failOnWarning").map { it.toBoolean() }.getOrElse(true)

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
        // NullAway's JSpecify mode needs javac 21.0.8+ (-XDaddTypeAnnotationsToSymbol); any installed 21 would do
        // otherwise, as Qodana's older OpenJDK 21.0.2 did. Temurin is what CI installs, or what foojay provisions.
        vendor.set(JvmVendorSpec.ADOPTIUM)
    }
}

dependencies {
    implementation(libs.jspecify)
    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

checkstyle {
    toolVersion = libs.versions.checkstyle.get()
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    maxWarnings = 0
    maxErrors = 0
    isIgnoreFailures = false
}

tasks.withType<Checkstyle>().configureEach {
    exclude("**/module-info.java")
    // production files stay small; tests, integration tests and fixtures may hold more cases in one file
    configProperties = mapOf("fileLengthMax" to if (name == "checkstyleMain") 800 else 2100)
}

jacoco {
    toolVersion = libs.versions.jacoco.get()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(
        listOf(
            "-XDcompilePolicy=simple",
            "--should-stop=ifError=FLOW",
            "-Xmaxwarns", "10000"
        )
    )
    if (failOnWarning) {
        options.compilerArgs.add("-Werror")
    }
    options.errorprone {
        disableWarningsInGeneratedCode.set(true)
        allSuggestionsAsWarnings.set(true)
        disable("MissingSummary", "CanIgnoreReturnValueSuggester")
        warn(
            "EqualsMissingNullable",
            "FieldCanBeFinal",
            "InterruptedExceptionSwallowed",
            "MissingBraces",
            "MissingDefault",
            "ParameterMissingNullable",
            "PreferJavaTimeOverload",
            "RemoveUnusedImports",
            "UnnecessarilyFullyQualified",
            "UnnecessaryAnonymousClass",
            "UnnecessaryBoxedAssignment",
            "UnusedException",
            "CheckedExceptionNotThrown",
            "ConstantPatternCompile",
            "LambdaFunctionalInterface",
            "PrivateConstructorForUtilityClass"
        )
    }
}

class XlintArgumentProvider(@get:Input val lint: Provider<String>) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Xlint:${lint.get()}")
}

tasks.named<JavaCompile>("compileJava").configure {
    if (project.file("src/main/java/module-info.java").exists()) {
        options.javaModuleVersion.set(projectVersion)
    }
    options.compilerArgumentProviders.add(XlintArgumentProvider(pickleflow.javacLint))
    options.errorprone {
        error("NullAway")
        option("NullAway:OnlyNullMarked", "true")
        option("NullAway:JSpecifyMode", "true")
    }
}

tasks.named<JavaCompile>("compileTestJava").configure {
    options.compilerArgumentProviders.add(XlintArgumentProvider(pickleflow.testJavacLint))
    options.errorprone {
        disable("NullAway")
    }
}

// Test fixtures are test code, other modules' tests use: compiled as tests are.
plugins.withId("java-test-fixtures") {
    tasks.named<JavaCompile>("compileTestFixturesJava").configure {
        options.compilerArgumentProviders.add(XlintArgumentProvider(pickleflow.testJavacLint))
        options.errorprone {
            disable("NullAway")
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    finalizedBy(tasks.named("jacocoTestReport"))
}

tasks.named<JacocoReport>("jacocoTestReport").configure {
    dependsOn(tasks.withType<Test>())
    reports {
        xml.required.set(true)
        csv.required.set(true)
        html.required.set(true)
    }
}

val verifyNoInternalThirdPartyApis = tasks.register<VerifyNoInternalThirdPartyApisTask>("verifyNoInternalThirdPartyApis") {
    group = "verification"
    description = "Blocks usages of third-party internal or implementation classes and internal-annotated APIs."
    projectPath.set(project.path)
    allowedImplTypes.set(pickleflow.allowedThirdPartyImplTypes)
    classesDirs.from(sourceSets.named("main").map { it.output.classesDirs })
    compileClasspath.from(configurations.named("compileClasspath"))
    release.set(tasks.named<JavaCompile>("compileJava").flatMap { it.options.release })
    reportFile.set(layout.buildDirectory.file("reports/internal-api-check/verified.txt"))
}

tasks.named("check") {
    dependsOn(tasks.named("jacocoTestReport"), verifyNoInternalThirdPartyApis)
}

val mainDependencyConfigs: List<String> = listOf(
    "api",
    "implementation",
    "compileOnly",
    "compileOnlyApi",
    "runtimeOnly"
)
val mainExternalConfigs: List<String> = mainDependencyConfigs + "annotationProcessor"

val rootDirPath = rootProject.projectDir
val projectRelativeDir: String = project.projectDir.relativeTo(rootDirPath).invariantSeparatorsPath

val verifyModuleBoundaries = tasks.register<VerifyModuleBoundariesTask>("verifyModuleBoundaries") {
    group = "verification"
    description = "Verifies module layer boundaries and dependency directions."
    projectPath.set(project.path)
    relativeDir.set(projectRelativeDir)
    moduleLayers.set(PickleFlowModules.layers(project).mapKeys { (path, _) ->
        project.project(path).projectDir.relativeTo(rootDirPath).invariantSeparatorsPath
    })
    moduleInfoFiles.from(project.fileTree("src/main/java") { include("module-info.java") })
    metaInfServicesFiles.from(project.fileTree("src/main/resources/META-INF/services"))
}

afterEvaluate {
    val resolvedMainProjectDeps = mainDependencyConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ProjectDependency::class.java)
            ?.map { project.project(it.path).projectDir.relativeTo(rootDirPath).invariantSeparatorsPath }
            ?: emptyList()
    }
    val resolvedMainExternalDeps = mainExternalConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ExternalModuleDependency::class.java)
            ?.map { dep -> "${dep.group}:${dep.name}" }
            ?: emptyList()
    }
    // tests, test fixtures, integration tests and any other source set: all held to what tests may depend on
    val testDependencyConfigs = VerifyModuleBoundariesTask.testSideConfigurations(sourceSets, configurations)
    val resolvedTestProjectDeps = testDependencyConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ProjectDependency::class.java)
            ?.map { project.project(it.path).projectDir.relativeTo(rootDirPath).invariantSeparatorsPath }
            ?: emptyList()
    }
    verifyModuleBoundaries.configure {
        mainProjectDeps.set(resolvedMainProjectDeps)
        mainExternalDeps.set(resolvedMainExternalDeps)
        testProjectDeps.set(resolvedTestProjectDeps)
    }
}

tasks.named("check") {
    dependsOn(verifyModuleBoundaries)
}
