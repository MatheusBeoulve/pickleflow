import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "Runs one Cucumber suite on Cucumber and on PickleFlow and compares the cucumber.json each writes, " +
    "so CI tells where PickleFlow's run or report differs from Cucumber's (never published)."

dependencies {
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.cucumber.junit.platform.engine)
    testRuntimeOnly(project(":pickleflow-compat-cucumber-runtime"))
    testImplementation(libs.jakarta.json.api)
    testRuntimeOnly(libs.parsson)
    testImplementation(libs.cucumber.reporting)

    // the suite's Portuguese feature, as a project writing one gets its dialect
    testRuntimeOnly(project(":pickleflow-gherkin-dialect-pt"))

    pickleflowIndexer(project(":pickleflow-compat-cucumber-runtime"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
    options.compilerArgs.add("-parameters")
}

val parityDir = layout.buildDirectory.dir("parity")

// the suite on PickleFlow: its scenarios fail, pend and go undefined on purpose, so the run is what is checked
tasks.test {
    useJUnitPlatform { includeEngines("pickleflow") }
    ignoreFailures = true
    outputs.dir(parityDir)
}

// the same suite on Cucumber itself, writing the reference cucumber.json
val cucumberReference = tasks.register<Test>("cucumberReference") {
    description = "Runs the parity suite on Cucumber, writing the reference cucumber.json."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeEngines("cucumber") }
    ignoreFailures = true
    systemProperty("cucumber.features", "classpath:features/parity")
    systemProperty("cucumber.glue", "io.github.pickleflow.it.cucumberparity")
    systemProperty("cucumber.plugin", "json:" + parityDir.get().file("cucumber.json").asFile.absolutePath)
    systemProperty("cucumber.publish.quiet", "true")
    outputs.dir(parityDir)
}

// compares the two documents
val cucumberParity = tasks.register<Test>("cucumberParity") {
    description = "Compares the cucumber.json PickleFlow writes with the one Cucumber writes."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeEngines("junit-jupiter") }
    dependsOn(tasks.test, cucumberReference)
    systemProperty("parity.dir", parityDir.get().asFile.absolutePath)
}

tasks.check {
    dependsOn(cucumberParity)
}
