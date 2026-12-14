import org.gradle.api.GradleException
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    java
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenLocal()
    mavenCentral()
}

val pickleflowVersion = providers.gradleProperty("pickleflowVersion").getOrElse("0.1.0-SNAPSHOT")
val targetDirProp = providers.gradleProperty("targetDir").orNull
    ?: throw GradleException("Missing required Gradle property -PtargetDir=<path-to-cucumber-project>")
val targetRoot = file(targetDirProp)
if (!targetRoot.isDirectory) {
    throw GradleException("Target directory does not exist: ${targetRoot.absolutePath}")
}

val excludeTestPatterns = providers.gradleProperty("excludeTestPatterns")
    .getOrElse("**/Run*Test.java,**/Run*IT.java")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)

val extraTestDeps = providers.gradleProperty("extraTestDeps")
    .getOrElse("")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)

val mainJava = targetRoot.resolve("src/main/java")
val mainResources = targetRoot.resolve("src/main/resources")
val testJava = targetRoot.resolve("src/test/java")
val testResources = targetRoot.resolve("src/test/resources")

val generatedResourcesDir = layout.buildDirectory.dir("generated-pickleflow-resources")
val writeJunitPlatformProps = tasks.register("writePickleflowJunitPlatformProps") {
    outputs.dir(generatedResourcesDir)
    doLast {
        val dir = generatedResourcesDir.get().asFile
        dir.mkdirs()
        dir.resolve("junit-platform.properties").writeText(
            """
            pickleflow.reporting.junit-xml.enabled=true
            pickleflow.reporting.junit-xml.output-dir=build/test-results/pickleflow
            """.trimIndent() + "\n"
        )
    }
}

sourceSets {
    main {
        java.setSrcDirs(listOf(mainJava).filter { it.exists() })
        resources.setSrcDirs(listOf(mainResources).filter { it.exists() })
    }
    test {
        java.setSrcDirs(listOf(testJava).filter { it.exists() })
        excludeTestPatterns.forEach { java.exclude(it) }
        resources.setSrcDirs(listOf(testResources).filter { it.exists() })
    }
}

tasks.named<ProcessResources>("processTestResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(writeJunitPlatformProps)
}

dependencies {
    implementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:$pickleflowVersion"))

    testImplementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:$pickleflowVersion"))
    testImplementation("io.github.matheusbeoulve.pickleflow.starter:pickleflow-starter-standalone")
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-processor")
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-processor-cucumber")

    testAnnotationProcessor(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:$pickleflowVersion"))
    testAnnotationProcessor("io.github.matheusbeoulve.pickleflow:pickleflow-processor")
    testAnnotationProcessor("io.github.matheusbeoulve.pickleflow:pickleflow-processor-cucumber")

    testImplementation("io.cucumber:cucumber-java:7.20.1")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")

    extraTestDeps.forEach { dep ->
        testImplementation(dep)
    }
}

tasks.named<JavaCompile>("compileTestJava") {
    options.encoding = "UTF-8"
    if (testResources.isDirectory) {
        options.compilerArgs.addAll(
            listOf(
                "-proc:full",
                "-Apickleflow.features=${testResources.absolutePath}"
            )
        )
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform {
        includeEngines("pickleflow")
    }
    modularity.inferModulePath.set(false)

    val reportFile = layout.buildDirectory.file("test-results/pickleflow/TEST-pickleflow.xml")
    systemProperty("pickleflow.reporting.junit-xml.enabled", "true")
    systemProperty(
        "pickleflow.reporting.junit-xml.output-dir",
        reportFile.get().asFile.parentFile.absolutePath
    )

    doFirst {
        reportFile.get().asFile.delete()
    }
    doLast {
        val file = reportFile.get().asFile
        check(file.isFile && file.length() > 0L) {
            "Expected PickleFlow JUnit XML report at ${file.absolutePath}"
        }
        val xml = file.readText()
        check(xml.contains("<testsuite") && xml.contains("<testcase")) {
            "Expected <testsuite and <testcase in JUnit XML report:\n$xml"
        }
        check(xml.contains("failures=\"0\"") && xml.contains("errors=\"0\"")) {
            "Expected zero failures and zero errors in JUnit XML report:\n$xml"
        }
    }
}
