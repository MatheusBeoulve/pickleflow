import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider

plugins {
    base
}

group = "io.github.pickleflow"
description = "WebAssembly integration test (Node and headless Chrome), with the conformance kit's validation cases in Node; never published."

val wasmBundle: Configuration = configurations.create("wasmBundle") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    wasmBundle(project(path = ":pickleflow-gherkin-wasm", configuration = "wasmBundle"))
}

val wasmItSkip: Boolean = providers.gradleProperty("wasmItSkip").map { it.toBoolean() }.getOrElse(false)
val wasmItBrowserSkip: Boolean = providers.gradleProperty("wasmItBrowserSkip").map { it.toBoolean() }.getOrElse(wasmItSkip)

// The conformance kit's cases: Node checks its validation cases against the bundle.
val conformanceCases: File = rootProject.file("conformance/cases")

val nodeStamp: Provider<RegularFile> = layout.buildDirectory.file("reports/wasm-it/node.stamp")
val browserStamp: Provider<RegularFile> = layout.buildDirectory.file("reports/wasm-it/browser.stamp")

val runInNode: TaskProvider<Exec> = tasks.register<Exec>("runInNode") {
    onlyIf { !wasmItSkip }
    workingDir = projectDir
    inputs.files(wasmBundle).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/js").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(conformanceCases).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(nodeStamp)
    outputs.cacheIf { true }
    executable = "node"
    doFirst {
        args("src/test/js/run-node.mjs", wasmBundle.singleFile.absolutePath, conformanceCases.absolutePath)
    }
    doLast {
        val stamp = nodeStamp.get().asFile
        stamp.parentFile.mkdirs()
        stamp.writeText("ok\n")
    }
}

val runInBrowser: TaskProvider<Exec> = tasks.register<Exec>("runInBrowser") {
    onlyIf { !wasmItBrowserSkip }
    workingDir = projectDir
    inputs.files(wasmBundle).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/js").withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(browserStamp)
    executable = "node"
    doFirst {
        args("src/test/js/run-browser.mjs", wasmBundle.singleFile.absolutePath)
    }
    doLast {
        val stamp = browserStamp.get().asFile
        stamp.parentFile.mkdirs()
        stamp.writeText("ok\n")
    }
}

tasks.named("check") {
    dependsOn(runInNode, runInBrowser)
}
