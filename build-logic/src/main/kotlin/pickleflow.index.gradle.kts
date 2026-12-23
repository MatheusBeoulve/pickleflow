import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.testing.Test
import java.util.concurrent.Callable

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
    library.set(true)
    classesDirs.from(sourceSets.named("main").map { it.output.classesDirs })
    dependencyClasspath.from(configurations.named("compileClasspath"))
    indexerClasspath.from(pickleflowIndexer)
    parallel.set(pickleflowIndex.parallel)
    outputDir.set(mainOutputDir)
}

// Where indexMainPickleFlow writes, while indexMain is on: a skipped run leaves its last output behind. Only the
// location, not the task's output: an IDE's import reads it before any task runs, and builtBy orders the tasks.
val mainIndex = pickleflowIndex.indexMain.map { indexed ->
    if (indexed) setOf(mainOutputDir.get()) else emptySet()
}

// The indexes are outputs of their source sets, so whatever reads a source set's output gets them and builds them
// first: the classes tasks, the test task and an IDE's import of the project, whose runs see no Test task.
sourceSets.named("main") {
    output.dir(mapOf("builtBy" to indexMainPickleFlow), mainIndex)
}

tasks.named<Jar>("jar") {
    exclude("META-INF/pickleflow/generated.txt")
}

val indexTestPickleFlow = tasks.register<PickleFlowIndexTask>("indexTestPickleFlow") {
    dependsOn(tasks.matching { it.name in setOf("compileTestJava", "compileTestKotlin", "compileTestGroovy") })
    dependsOn(indexMainPickleFlow)
    projectId.set(pickleflowIndex.projectId)
    library.set(false)
    classesDirs.from(sourceSets.named("test").map { it.output.classesDirs })
    // Unless they are indexed as a library of their own, the main classes are the tests' project too.
    classesDirs.from(pickleflowIndex.indexMain.flatMap { indexed ->
        if (indexed) provider { emptySet() } else sourceSets.named("main").map { it.output.classesDirs.files }
    })
    // The test runtime class path holds the main classes and the libraries: types the glue uses. It is put together
    // here without the test output's own directories, which hold this task's output.
    dependencyClasspath.from(
        sourceSets.named("test").map { it.output.classesDirs },
        tasks.named(sourceSets.getByName("test").processResourcesTaskName),
        sourceSets.named("main").map { it.output },
        configurations.named("testRuntimeClasspath")
    )
    indexerClasspath.from(pickleflowIndexer)
    featureDirs.from(pickleflowIndex.featureDir.map { listOf(it) }.orElse(emptyList()))
    resourceDirs.from(sourceSets.named("test").map { it.resources.srcDirs })
    featureUris.set(pickleflowIndex.featureUris)
    parallel.set(pickleflowIndex.parallel)
    outputDir.set(testOutputDir)
}

sourceSets.named("test") {
    output.dir(mapOf("builtBy" to indexTestPickleFlow), testOutputDir)
}

tasks.named<Test>("test") {
    dependsOn(indexTestPickleFlow)
    modularity.inferModulePath.set(false)
    // The index's output holds tests only when it holds a specification: a module without features, such as a
    // step library, has no tests there, and Gradle would take it for tests it cannot find.
    val testIndex = indexTestPickleFlow.flatMap { it.outputDir }
    testClassesDirs += files(Callable {
        val dir = testIndex.get().asFile
        if (dir.resolve("META-INF/services/io.github.pickleflow.platform.api.ExecutableSpecification").isFile) listOf(dir)
        else emptyList()
    }).builtBy(indexTestPickleFlow)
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
