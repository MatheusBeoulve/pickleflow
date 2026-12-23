import net.ltgt.gradle.errorprone.errorprone
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.kotlin.jvm)
    groovy
}

description = "The glue contract every host that reads JVM glue meets: fixture glue in Java, Kotlin and Groovy, and " +
    "what each host must read of it, in the interchange formats (never published)."

// The fixture glue: one package per case, tck.<case>, in Java, Kotlin and Groovy. Gradle compiles it for the hosts
// that read class files; its text ships in the jar for the hosts that read sources.
val fixtures: SourceSet = sourceSets.create("fixtures")

dependencies {
    implementation(project(":pickleflow-glue-rules"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(project(":pickleflow-interchange"))

    testImplementation(project(":pickleflow-compat-cucumber-dialect"))

    "fixturesImplementation"(libs.jspecify)
    "fixturesImplementation"(project(":pickleflow-glue-annotation-api"))
    "fixturesImplementation"(project(":pickleflow-annotation-api"))
    "fixturesImplementation"(project(":pickleflow-indexer-api"))
    "fixturesImplementation"(project(":pickleflow-platform-api"))
    "fixturesImplementation"(project(":pickleflow-gherkin-model"))
    "fixturesImplementation"(platform(libs.cucumber.bom))
    "fixturesImplementation"(libs.cucumber.java)
    "fixturesImplementation"(libs.groovy)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-java-parameters")
    }
}

// The fixtures are test code, compiled as the conventions compile tests: no NullAway, the test lint.
tasks.named<JavaCompile>("compileFixturesJava") {
    options.compilerArgs.add("-Xlint:all,-processing,-missing-explicit-ctor")
    options.errorprone {
        disable("NullAway")
    }
}

tasks.named<GroovyCompile>("compileFixturesGroovy") {
    groovyOptions.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

// The fixture sources, as text, and an index of them, for hosts that read sources.
val fixtureSourceDirs = listOf("java", "kotlin", "groovy").map { layout.projectDirectory.dir("src/fixtures/$it") }
val fixtureSourceIndex = tasks.register("fixtureSourceIndex") {
    val output = layout.buildDirectory.dir("generated/fixture-index")
    inputs.files(fixtureSourceDirs)
    outputs.dir(output)
    doLast {
        val paths = fixtureSourceDirs.flatMap { dir ->
            val root = dir.asFile
            root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        }.sorted()
        val file = output.get().file("pickleflow/glue-tck/sources.txt").asFile
        file.parentFile.mkdirs()
        file.writeText(paths.joinToString("\n", postfix = "\n"))
    }
}

tasks.named<ProcessResources>("processResources") {
    from(fixtureSourceDirs) { into("pickleflow/glue-tck/sources") }
    from(fixtureSourceIndex)
}

// The compiled fixtures, for hosts that read class files.
val fixtureClasses: Configuration = configurations.create("fixtureClasses") {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts {
    fixtures.output.classesDirs.forEach { dir ->
        add(fixtureClasses.name, dir) { builtBy(fixtures.output) }
    }
}

tasks.named<Test>("test") {
    dependsOn(fixtures.output)
}
