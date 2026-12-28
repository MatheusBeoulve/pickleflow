import org.gradle.api.GradleException
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    java
    id("io.github.pickleflow")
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
val cucumberVersion = providers.gradleProperty("cucumberVersion").getOrElse("7.20.1")
val junitVersion = providers.gradleProperty("junitVersion").getOrElse("5.10.2")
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

// Added to the main and test code alike: a target's own application code may need them too
val extraTestDeps = providers.gradleProperty("extraTestDeps")
    .getOrElse("")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)

// Platforms (BOMs) versioning the extra dependencies, such as the Spring Boot one a target builds with
val extraPlatforms = providers.gradleProperty("extraPlatforms")
    .getOrElse("")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)

// PickleFlow configuration a target needs, as key=value pairs: such as pickleflow.parallelism=1 for one whose
// scenarios hand state to the next through static fields, as Cucumber's one thread runs them
val pickleflowProperties = providers.gradleProperty("pickleflowProperties")
    .getOrElse("")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)
    .associate { pair ->
        val at = pair.indexOf('=')
        if (at <= 0) throw GradleException("pickleflowProperties takes key=value pairs: $pair")
        pair.substring(0, at) to pair.substring(at + 1)
    }

val cucumberProperties = providers.gradleProperty("cucumberProperties")
    .getOrElse("")
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)
    .associate { pair ->
        val at = pair.indexOf('=')
        if (at <= 0) throw GradleException("cucumberProperties takes key=value pairs: $pair")
        pair.substring(0, at) to pair.substring(at + 1)
    }

val mainJava = targetRoot.resolve("src/main/java")
val mainResources = targetRoot.resolve("src/main/resources")
val testJava = targetRoot.resolve("src/test/java")
val testResources = targetRoot.resolve("src/test/resources")

val generatedResourcesDir = layout.buildDirectory.dir("generated-pickleflow-resources")
val writePickleflowProps = tasks.register("writePickleflowProps") {
    outputs.dir(generatedResourcesDir)
    doLast {
        val dir = generatedResourcesDir.get().asFile
        dir.mkdirs()
        dir.resolve("pickleflow.properties").writeText(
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
        // Beside the classes, as the targets' Maven builds put them: CDI reads the entry holding META-INF/beans.xml
        output.setResourcesDir(java.classesDirectory)
    }
}

tasks.named<ProcessResources>("processTestResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(writePickleflowProps)
}

dependencies {
    implementation(platform("io.github.pickleflow:pickleflow-bom:$pickleflowVersion"))
    implementation(platform("io.cucumber:cucumber-bom:$cucumberVersion"))
    implementation(platform("org.junit:junit-bom:$junitVersion"))

    testImplementation(platform("io.github.pickleflow:pickleflow-bom:$pickleflowVersion"))
    testImplementation("io.github.pickleflow:pickleflow-starter-standalone-junit5")
    testImplementation("io.github.pickleflow:pickleflow-compat-cucumber-runtime")

    pickleflowIndexer(platform("io.github.pickleflow:pickleflow-bom:$pickleflowVersion"))
    pickleflowIndexer("io.github.pickleflow:pickleflow-indexer:$pickleflowVersion")
    pickleflowIndexer("io.github.pickleflow:pickleflow-compat-cucumber-runtime:$pickleflowVersion")

    testImplementation("io.cucumber:cucumber-java")
    testImplementation("io.cucumber:cucumber-junit-platform-engine")
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    extraPlatforms.forEach { bom ->
        implementation(platform(bom))
    }
    extraTestDeps.forEach { dep ->
        implementation(dep)
    }
}

// Features live in testResources (already on the test classpath), so PickleFlow discovers them as
// classpath:... URIs just like Cucumber does.

// As the targets' Maven builds compile: parameter names kept, which Spring MVC binds request values by
tasks.named<JavaCompile>("compileJava") {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.named<JavaCompile>("compileTestJava") {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-proc:none", "-parameters"))
}

val cucumberJsonReport = layout.buildDirectory.file("compat/cucumber.json")
val pickleflowJsonReport = layout.buildDirectory.file("compat/pickleflow.json")

val featureClasspathDirs = if (testResources.isDirectory) {
    testResources.walkTopDown()
        .filter { it.isFile && it.extension == "feature" }
        .map { it.parentFile.relativeTo(testResources).invariantSeparatorsPath }
        .distinct()
        .sorted()
        .map { rel -> if (rel.isEmpty()) "classpath:" else "classpath:$rel" }
        .toList()
} else {
    emptyList()
}

val cucumberTest = tasks.register<Test>("cucumberTest") {
    description = "Runs the target project's scenarios with Cucumber and writes cucumber.json."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    // Exclude PickleFlow compat modules so Cucumber runs unmodified against its own runtime.
    classpath = sourceSets.test.get().runtimeClasspath.filter { !it.name.startsWith("pickleflow-") }
    useJUnitPlatform {
        includeEngines("cucumber")
    }
    modularity.inferModulePath.set(false)
    if (featureClasspathDirs.isNotEmpty()) {
        systemProperty("cucumber.features", featureClasspathDirs.joinToString(","))
    }
    cucumberProperties.forEach { (key, value) -> systemProperty(key, value) }
    systemProperty("cucumber.plugin", "json:" + cucumberJsonReport.get().asFile.absolutePath)
    systemProperty("cucumber.publish.quiet", "true")

    doFirst {
        val file = cucumberJsonReport.get().asFile
        file.parentFile.mkdirs()
        file.delete()
    }
    doLast {
        val file = cucumberJsonReport.get().asFile
        check(file.isFile && file.length() > 0L) {
            "Expected Cucumber JSON report at ${file.absolutePath}"
        }
    }
}

tasks.named<Test>("test") {
    mustRunAfter(cucumberTest)
    useJUnitPlatform {
        includeEngines("pickleflow")
    }
    modularity.inferModulePath.set(false)

    val reportFile = layout.buildDirectory.file("test-results/pickleflow/TEST-pickleflow.xml")
    pickleflowProperties.forEach { (key, value) -> systemProperty(key, value) }
    systemProperty("pickleflow.reporting.junit-xml.enabled", "true")
    systemProperty(
        "pickleflow.reporting.junit-xml.output-dir",
        reportFile.get().asFile.parentFile.absolutePath
    )
    systemProperty("pickleflow.reporting.cucumber-json.file", pickleflowJsonReport.get().asFile.absolutePath)

    doFirst {
        reportFile.get().asFile.delete()
        val json = pickleflowJsonReport.get().asFile
        json.parentFile.mkdirs()
        json.delete()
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
        val json = pickleflowJsonReport.get().asFile
        check(json.isFile && json.length() > 0L) {
            "Expected PickleFlow Cucumber JSON report at ${json.absolutePath}"
        }
    }
}
