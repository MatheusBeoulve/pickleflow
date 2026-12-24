import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskProvider
import org.teavm.gradle.api.OptimizationLevel
import org.teavm.gradle.tasks.DevServerTask
import org.teavm.gradle.tasks.GenerateJavaScriptTask
import org.teavm.gradle.tasks.GenerateWasmGCTask

plugins {
    id("pickleflow.library-conventions")
    alias(libs.plugins.teavm)
}

description = "TeaVM WebAssembly GC build of PickleFlow's reports, plus ES module facade, TypeScript types and Node test suite: every report from a run's events, for a host of any language."

pickleflow {
    // TeaVM's classes carry IntelliJ annotations not on the compile classpath.
    javacLint.set("all,-processing,-classfile")
}

configurations.named("annotationProcessor") {
    // Only needed for TeaVM compiler extensions; its processor targets RELEASE_11 which fails -Werror on JDK 21.
    exclude(group = "org.teavm", module = "teavm-extension-annotation-processor")
}

val wasmBundle: Configuration = configurations.create("wasmBundle") {
    isCanBeConsumed = true
    isCanBeResolved = false
}

val wasmRuntime: Configuration = configurations.create("wasmRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    implementation(project(":pickleflow-reporting"))
    compileOnly(libs.teavm.classlib)
    compileOnly(libs.teavm.jso)
    compileOnly(libs.teavm.jso.apis)

    testImplementation(libs.json.schema.validator)

    wasmRuntime(libs.teavm.core) {
        isTransitive = false
    }
}

teavm {
    all {
        mainClass.set("io.github.pickleflow.reporting.wasm.PickleFlowReporting")
        optimization.set(OptimizationLevel.AGGRESSIVE)
    }
    wasmGC {
        obfuscated.set(true)
        relativePathInOutputDir.set("")
        targetFileName.set("pickleflow-reporting.wasm")
        outputDir.set(layout.buildDirectory.dir("teavm-wasm"))
    }
}

// TeaVM collects the Java sources of every dependency for source maps, which this build does not make. It fetches
// them with a dependency notation Gradle 10 removes, so the collection is left empty instead.
tasks.withType<GenerateWasmGCTask>().configureEach { sourceFiles.setFrom() }
tasks.withType<GenerateJavaScriptTask>().configureEach { sourceFiles.setFrom() }
tasks.withType<DevServerTask>().configureEach { sourceFiles.setFrom() }

val assembleWasmBundle: TaskProvider<Sync> = tasks.register<Sync>("assembleWasmBundle") {
    dependsOn(tasks.named("generateWasmGC"))
    into(layout.buildDirectory.dir("wasm"))
    from(layout.buildDirectory.dir("teavm-wasm")) {
        include("pickleflow-reporting.wasm")
    }
    from("src/main/js")
    from(provider {
        zipTree(wasmRuntime.singleFile).matching {
            include("org/teavm/backend/wasm/wasm-gc-module-runtime.min.js")
        }
    }) {
        eachFile {
            path = name
        }
        includeEmptyDirs = false
    }
}

artifacts {
    add(wasmBundle.name, layout.buildDirectory.dir("wasm")) {
        builtBy(assembleWasmBundle)
    }
}

val wasmArchive: TaskProvider<Zip> = tasks.register<Zip>("wasmArchive") {
    group = "distribution"
    description = "Packages the browser/Node Wasm distribution as the wasm classifier artifact."
    dependsOn(assembleWasmBundle)
    from(layout.buildDirectory.dir("wasm"))
    archiveBaseName.set("pickleflow-reporting-wasm")
    archiveClassifier.set("wasm")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}

publishing {
    publications {
        named<MavenPublication>("mavenJava") {
            artifact(wasmArchive)
        }
    }
}

// The bundle in Node, writing the same reports from the same run as the JVM does: both are held to one set of
// expected reports, the JVM by this module's JUnit tests.
val wasmTestSkip: Boolean = providers.gradleProperty("wasmTestSkip").map { it.toBoolean() }.getOrElse(false)
val wasmTestStamp: Provider<RegularFile> = layout.buildDirectory.file("reports/wasm/node-test.stamp")
val expectedReports = "src/test/resources/io/github/pickleflow/reporting/wasm"

val testInNode: TaskProvider<Exec> = tasks.register<Exec>("testInNode") {
    dependsOn(assembleWasmBundle)
    onlyIf { !wasmTestSkip }
    workingDir = projectDir
    inputs.dir(layout.buildDirectory.dir("wasm")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/js").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(expectedReports).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(wasmTestStamp)
    outputs.cacheIf { true }
    environment("PICKLEFLOW_WASM_DIR", "build/wasm")
    environment("PICKLEFLOW_EXPECTED_REPORTS", expectedReports)
    commandLine("node", "--test", "--test-isolation=none", "--test-reporter=spec",
        "src/test/js/pickleflow-reporting.test.mjs")
    doLast {
        val stamp = wasmTestStamp.get().asFile
        stamp.parentFile.mkdirs()
        stamp.writeText("ok\n")
    }
}

tasks.named("assemble") {
    dependsOn(assembleWasmBundle)
}

tasks.named("check") {
    dependsOn(testInNode)
}
