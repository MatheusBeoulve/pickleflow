import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.testing.Test

interface PickleFlowIndexExtension {
    val projectId: Property<String>
    val indexMain: Property<Boolean>
    val parallel: Property<Boolean>
    val featureDir: DirectoryProperty
    val featureUris: ListProperty<String>
    val verifyJunitXmlReport: Property<Boolean>
}

val pickleflowIndex = extensions.create<PickleFlowIndexExtension>("pickleflowIndex")
pickleflowIndex.projectId.convention(project.path)
pickleflowIndex.indexMain.convention(false)
pickleflowIndex.parallel.convention(true)
pickleflowIndex.featureDir.convention(layout.projectDirectory.dir("src/test/resources/features"))
pickleflowIndex.featureUris.convention(emptyList())
pickleflowIndex.verifyJunitXmlReport.convention(false)

val pickleflowIndexer = configurations.create("pickleflowIndexer") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    pickleflowIndexer(project(":pickleflow-indexer"))
}

val sourceSets = extensions.getByType<SourceSetContainer>()
val mainOutputDir = layout.buildDirectory.dir("generated/pickleflow/main")
val testOutputDir = layout.buildDirectory.dir("generated/pickleflow/test")

val indexMainPickleFlow = tasks.register<PickleFlowIndexTask>("indexMainPickleFlow") {
    onlyIf { pickleflowIndex.indexMain.get() }
    dependsOn(tasks.matching { it.name in setOf("compileJava", "compileKotlin", "compileGroovy") })
    projectId.set(pickleflowIndex.projectId.map { "$it:lib" })
    classesDirs.from(sourceSets.named("main").map { it.output.classesDirs })
    dependencyClasspath.from(configurations.named("compileClasspath"))
    indexerClasspath.from(pickleflowIndexer)
    parallel.set(pickleflowIndex.parallel)
    outputDir.set(mainOutputDir)
}

tasks.named<Jar>("jar") {
    dependsOn(indexMainPickleFlow)
    from(indexMainPickleFlow.flatMap { it.outputDir }) {
        exclude("META-INF/services/io.pickleflow.platform.api.ExecutableSpecification")
        exclude("pickleflow/specification/**")
    }
}

val indexTestPickleFlow = tasks.register<PickleFlowIndexTask>("indexTestPickleFlow") {
    dependsOn(tasks.matching { it.name in setOf("compileTestJava", "compileTestKotlin", "compileTestGroovy") })
    dependsOn(indexMainPickleFlow)
    projectId.set(pickleflowIndex.projectId)
    classesDirs.from(sourceSets.named("test").map { it.output.classesDirs })
    dependencyClasspath.from(
        configurations.named("testRuntimeClasspath"),
        indexMainPickleFlow.flatMap { it.outputDir }
    )
    indexerClasspath.from(pickleflowIndexer)
    featureDirs.from(pickleflowIndex.featureDir)
    featureUris.set(pickleflowIndex.featureUris)
    parallel.set(pickleflowIndex.parallel)
    outputDir.set(testOutputDir)
}

tasks.named<Test>("test") {
    dependsOn(indexTestPickleFlow)
    modularity.inferModulePath.set(false)
    testClassesDirs = testClassesDirs + files(indexTestPickleFlow.flatMap { it.outputDir })
    classpath = files(
        indexTestPickleFlow.flatMap { it.outputDir },
        indexMainPickleFlow.flatMap { it.outputDir }
    ) + classpath
    val verifyReport = pickleflowIndex.verifyJunitXmlReport
    val reportFile = layout.buildDirectory.file("test-results/pickleflow/TEST-pickleflow.xml")
    doFirst {
        if (verifyReport.get()) {
            reportFile.get().asFile.delete()
        }
    }
    doLast {
        if (verifyReport.get()) {
            val file = reportFile.get().asFile
            check(file.isFile && file.length() > 0L) {
                "Expected PickleFlow JUnit XML report at ${file.absolutePath}"
            }
            val xml = file.readText()
            check(xml.contains("<testsuite") && xml.contains("<testcase") && xml.contains("failures=\"0\"")) {
                "Unexpected JUnit XML report contents:\n$xml"
            }
        }
    }
}
