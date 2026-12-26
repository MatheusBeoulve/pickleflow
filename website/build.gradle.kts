import org.gradle.api.DefaultTask
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.bundling.Zip
import javax.inject.Inject

plugins {
    base
}

group = "io.github.pickleflow"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")
description = "Static website bundle (Violet Cloud) and root README generator for PickleFlow."

val javaVersion: String = providers.gradleProperty("javaVersion").getOrElse("21")

val wasmBundle = configurations.create("wasmBundle") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val reportingWasmBundle = configurations.create("reportingWasmBundle") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    wasmBundle(project(":pickleflow-gherkin-wasm", configuration = "wasmBundle"))
    reportingWasmBundle(project(":pickleflow-reporting-wasm", configuration = "wasmBundle"))
}

val siteCoreDir = layout.buildDirectory.dir("site-core")
val generatedReadmeFile = layout.buildDirectory.file("generated/README.md")
val generatedArchitectureFile = layout.buildDirectory.file("generated/architecture.md")
val generatedFrameworksFile = layout.buildDirectory.file("generated/frameworks.md")
val distDir = layout.buildDirectory.dir("dist")
val verifyStampFile = layout.buildDirectory.file("reports/website/verify.stamp")
val playgroundBundle = layout.buildDirectory.file("playground/playground.js")
val nodeModules = layout.projectDirectory.dir("node_modules")

// The build-time tools (CodeMirror and esbuild) at the versions package-lock.json records; their install scripts
// do not run. The published site is static files.
val npmCi = tasks.register<Exec>("npmCi") {
    group = "build setup"
    description = "Installs the website's build-time npm packages from package-lock.json."
    workingDir = projectDir
    inputs.files(layout.projectDirectory.file("package.json"), layout.projectDirectory.file("package-lock.json"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(nodeModules)
    commandLine("npm", "ci", "--ignore-scripts", "--no-audit", "--no-fund")
}

val bundlePlayground = tasks.register<Exec>("bundlePlayground") {
    group = "build"
    description = "Bundles the playground editor (CodeMirror over the WebAssembly Gherkin session, and the reports of a simulated run) with esbuild."
    dependsOn(npmCi)
    workingDir = projectDir
    inputs.dir(layout.projectDirectory.dir("src/playground")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(layout.projectDirectory.file("package-lock.json")).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(playgroundBundle)
    outputs.cacheIf { true }
    commandLine(
        "node", "node_modules/esbuild/bin/esbuild", "src/playground/main.mjs",
        "--bundle", "--format=esm", "--minify", "--target=es2022", "--legal-comments=none",
        "--outfile=" + playgroundBundle.get().asFile.absolutePath
    )
}

val generateSiteAndReadme = tasks.register<Exec>("generateSiteAndReadme") {
    group = "documentation"
    description = "Generates the Violet Cloud static website core and README.md from website/src/data/project.mjs."
    workingDir = projectDir

    inputs.property("version", project.version.toString())
    inputs.property("group", project.group.toString())
    inputs.property("javaVersion", javaVersion)
    inputs.dir(layout.projectDirectory.dir("src/data")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(layout.projectDirectory.dir("src/assets")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(layout.projectDirectory.dir("src/static")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        layout.projectDirectory.file("src/build.mjs"),
        layout.projectDirectory.file("src/markdown.mjs"),
        layout.projectDirectory.file("src/render-architecture.mjs"),
        layout.projectDirectory.file("src/render-frameworks.mjs"),
        layout.projectDirectory.file("src/render-readme.mjs"),
        layout.projectDirectory.file("src/render-site.mjs"),
        rootProject.layout.projectDirectory.file("docs/extended-gherkin.md"),
        rootProject.layout.projectDirectory.file("docs/cucumber-migration.md")
    ).withPathSensitivity(PathSensitivity.RELATIVE)

    outputs.dir(siteCoreDir)
    outputs.file(generatedReadmeFile)
    outputs.file(generatedArchitectureFile)
    outputs.file(generatedFrameworksFile)
    outputs.cacheIf { true }

    environment("PICKLEFLOW_VERSION", project.version.toString())
    environment("PICKLEFLOW_GROUP", project.group.toString())
    environment("PICKLEFLOW_JAVA_VERSION", javaVersion)
    environment("PICKLEFLOW_OUT_SITE", siteCoreDir.get().asFile.absolutePath)
    environment("PICKLEFLOW_OUT_README", generatedReadmeFile.get().asFile.absolutePath)
    environment("PICKLEFLOW_OUT_ARCHITECTURE", generatedArchitectureFile.get().asFile.absolutePath)
    environment("PICKLEFLOW_OUT_FRAMEWORKS", generatedFrameworksFile.get().asFile.absolutePath)
    environment("PICKLEFLOW_DOCS_DIR", rootProject.layout.projectDirectory.dir("docs").asFile.absolutePath)

    commandLine("node", "src/build.mjs")
}

val assembleSite = tasks.register<Sync>("assembleSite") {
    group = "build"
    description = "Assembles the complete static website bundle including the WebAssembly GC playground."
    dependsOn(generateSiteAndReadme)
    into(distDir)
    from(siteCoreDir)
    from(bundlePlayground)
    from(wasmBundle) {
        into("wasm")
        exclude("sample.html")
    }
    // the reports beside the parser: the TeaVM runtime script they share is the same file, served once
    from(reportingWasmBundle) {
        into("wasm")
        include("pickleflow-reporting.mjs", "pickleflow-reporting.wasm")
    }
}

val packageSite = tasks.register<Zip>("packageSite") {
    group = "distribution"
    description = "Packages the static website bundle into a distributable ZIP archive."
    dependsOn(assembleSite)
    from(assembleSite)
    archiveBaseName.set("pickleflow-website")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}

abstract class SyncReadmeAndLogosTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val generatedReadme: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val generatedArchitecture: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val generatedFrameworks: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceLogoIcon: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceLogoHorizontal: RegularFileProperty

    @get:OutputFile
    abstract val targetReadme: RegularFileProperty

    @get:OutputFile
    abstract val targetArchitecture: RegularFileProperty

    @get:OutputFile
    abstract val targetFrameworks: RegularFileProperty

    @get:OutputFile
    abstract val targetLogoIcon: RegularFileProperty

    @get:OutputFile
    abstract val targetLogoHorizontal: RegularFileProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun sync() {
        fs.copy {
            from(generatedReadme)
            into(targetReadme.get().asFile.parentFile)
            rename { targetReadme.get().asFile.name }
        }
        fs.copy {
            from(generatedArchitecture)
            into(targetArchitecture.get().asFile.parentFile)
            rename { targetArchitecture.get().asFile.name }
        }
        fs.copy {
            from(generatedFrameworks)
            into(targetFrameworks.get().asFile.parentFile)
            rename { targetFrameworks.get().asFile.name }
        }
        fs.copy {
            from(sourceLogoIcon, sourceLogoHorizontal)
            into(targetLogoIcon.get().asFile.parentFile)
        }
    }
}

val syncReadme = tasks.register<SyncReadmeAndLogosTask>("syncReadme") {
    group = "documentation"
    description = "Updates root README.md, docs/architecture.md, docs/frameworks.md, and docs/assets/logo-*.svg from the website module."
    dependsOn(generateSiteAndReadme)
    generatedReadme.set(generatedReadmeFile)
    generatedArchitecture.set(generatedArchitectureFile)
    generatedFrameworks.set(generatedFrameworksFile)
    sourceLogoIcon.set(layout.projectDirectory.file("src/assets/logo-icon.svg"))
    sourceLogoHorizontal.set(layout.projectDirectory.file("src/assets/logo-horizontal.svg"))
    targetReadme.set(rootProject.layout.projectDirectory.file("README.md"))
    targetArchitecture.set(rootProject.layout.projectDirectory.file("docs/architecture.md"))
    targetFrameworks.set(rootProject.layout.projectDirectory.file("docs/frameworks.md"))
    targetLogoIcon.set(rootProject.layout.projectDirectory.file("docs/assets/logo-icon.svg"))
    targetLogoHorizontal.set(rootProject.layout.projectDirectory.file("docs/assets/logo-horizontal.svg"))
}

val verifySiteAndReadme = tasks.register<Exec>("verifySiteAndReadme") {
    group = "verification"
    description = "Verifies the static website bundle, Violet Cloud tokens, internal links, and README/docs/logo sync."
    dependsOn(assembleSite, generateSiteAndReadme)
    mustRunAfter(syncReadme)
    workingDir = projectDir

    inputs.dir(distDir).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(generatedReadmeFile).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(generatedArchitectureFile).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(generatedFrameworksFile).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(layout.projectDirectory.file("src/test/site.test.mjs")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("README.md")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("docs/architecture.md")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("docs/frameworks.md")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("docs/assets/logo-icon.svg")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("docs/assets/logo-horizontal.svg")).withPathSensitivity(PathSensitivity.RELATIVE)

    outputs.file(verifyStampFile)
    outputs.cacheIf { true }

    environment("PICKLEFLOW_DIST_DIR", distDir.get().asFile.absolutePath)
    environment("PICKLEFLOW_GENERATED_README", generatedReadmeFile.get().asFile.absolutePath)
    environment("PICKLEFLOW_GENERATED_ARCHITECTURE", generatedArchitectureFile.get().asFile.absolutePath)
    environment("PICKLEFLOW_GENERATED_FRAMEWORKS", generatedFrameworksFile.get().asFile.absolutePath)

    commandLine("node", "--test", "--test-reporter=spec", "src/test/site.test.mjs")

    doLast {
        val stamp = verifyStampFile.get().asFile
        stamp.parentFile.mkdirs()
        stamp.writeText("ok\n")
    }
}

tasks.named("assemble") {
    dependsOn(assembleSite, packageSite)
}

tasks.named("check") {
    dependsOn(verifySiteAndReadme)
}
