package io.pickleflow.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.testing.Test;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.Set;

/**
 * Gradle plugin running PickleFlow's polyglot Jandex+ASM indexer over compiled JVM bytecode
 * (Java, Kotlin, Groovy, Scala) with no {@code javac} annotation processor and no {@code kapt}.
 *
 * @since 0.1.0
 */
public final class PickleFlowPlugin implements Plugin<Project> {

    private static final String SPECIFICATION_SERVICE =
            "META-INF/services/io.pickleflow.platform.api.ExecutableSpecification";

    private static final Set<String> MAIN_COMPILERS = Set.of(
            "compileJava", "compileKotlin", "compileGroovy", "compileScala");
    private static final Set<String> TEST_COMPILERS = Set.of(
            "compileTestJava", "compileTestKotlin", "compileTestGroovy", "compileTestScala");

    /** Creates a new plugin instance. */
    public PickleFlowPlugin() {}

    @Override
    public void apply(Project project) {
        PickleFlowExtension ext = project.getExtensions().create("pickleflow", PickleFlowExtension.class);
        ext.getProjectId().convention(project.getPath());
        ext.getIndexMain().convention(false);
        ext.getParallel().convention(true);
        ext.getFeatureUris().convention(List.of());
        ext.getClasspathPrefixes().convention(List.of());

        Configuration indexerConfig = project.getConfigurations().create("pickleflowIndexer", cfg -> {
            cfg.setCanBeConsumed(false);
            cfg.setCanBeResolved(true);
        });
        String version = PickleFlowPlugin.class.getPackage().getImplementationVersion();
        if (version != null && !version.isBlank()) {
            project.getDependencies().add(indexerConfig.getName(),
                    "io.github.matheusbeoulve.pickleflow:pickleflow-indexer:" + version);
        }

        SourceSetContainer sourceSets = project.getExtensions().findByType(SourceSetContainer.class);
        if (sourceSets == null) {
            return;
        }

        Provider<Directory> mainOut = project.getLayout().getBuildDirectory().dir("generated/pickleflow/main");
        Provider<Directory> testOut = project.getLayout().getBuildDirectory().dir("generated/pickleflow/test");

        TaskProvider<PickleFlowIndexTask> indexMain = project.getTasks()
                .register("indexMainPickleFlow", PickleFlowIndexTask.class, task -> {
                    task.setGroup("verification");
                    task.setDescription("Indexes compiled main classes as reusable PickleFlow library glue.");
                    task.onlyIf(ignored -> ext.getIndexMain().get());
                    task.dependsOn(project.getTasks().matching(t -> MAIN_COMPILERS.contains(t.getName())));
                    task.getProjectId().set(ext.getProjectId().map(id -> id + ":lib"));
                    task.getLibrary().set(true);
                    task.getClassesDirs().from(sourceSets.named("main").map(ss -> ss.getOutput().getClassesDirs()));
                    task.getDependencyClasspath().from(project.getConfigurations().named("compileClasspath"));
                    task.getIndexerClasspath().from(indexerConfig);
                    task.getParallel().set(ext.getParallel());
                    task.getOutputDir().set(mainOut);
                });

        // Where indexMainPickleFlow writes, while indexMain is on: a skipped run leaves its last output behind. Only
        // the location, not the task's output: an IDE's import reads it before any task runs, and builtBy orders the
        // tasks.
        Provider<Set<Directory>> mainIndex = ext.getIndexMain().map(indexed -> indexed
                ? Set.of(mainOut.get())
                : Set.<Directory>of());

        // The indexes are outputs of their source sets, so whatever reads a source set's output gets them and builds
        // them first: the classes tasks, the test task and an IDE's import of the project, whose runs see no Test task.
        sourceSets.named("main", ss -> ss.getOutput().dir(Map.of("builtBy", indexMain), mainIndex));

        project.getTasks().withType(Jar.class).matching(t -> t.getName().equals("jar")).configureEach(
                jar -> jar.exclude("META-INF/pickleflow/generated.txt"));

        TaskProvider<PickleFlowIndexTask> indexTest = project.getTasks()
                .register("indexTestPickleFlow", PickleFlowIndexTask.class, task -> {
                    task.setGroup("verification");
                    task.setDescription("Indexes compiled test classes and validates feature files with Jandex+ASM.");
                    task.dependsOn(project.getTasks().matching(t -> TEST_COMPILERS.contains(t.getName())));
                    task.dependsOn(indexMain);
                    task.getProjectId().set(ext.getProjectId());
                    task.getLibrary().set(false);
                    task.getClassesDirs().from(sourceSets.named("test").map(ss -> ss.getOutput().getClassesDirs()));
                    // Unless they are indexed as a library of their own, the main classes are the tests' project
                    // too: their tags, converters and glue count, as if declared among the tests.
                    task.getClassesDirs().from(ext.getIndexMain().flatMap(indexed -> indexed
                            ? project.provider(Set::<File>of)
                            : sourceSets.named("main").map(ss -> ss.getOutput().getClassesDirs().getFiles())));
                    // The test runtime class path holds the main classes and the libraries: types the glue uses. It
                    // is put together here without the test output's own directories, which hold this task's output.
                    task.getDependencyClasspath().from(
                            sourceSets.named("test").map(ss -> ss.getOutput().getClassesDirs()),
                            project.getTasks().named(sourceSets.getByName("test").getProcessResourcesTaskName()),
                            sourceSets.named("main").map(SourceSet::getOutput),
                            project.getConfigurations().named("testRuntimeClasspath"));
                    task.getIndexerClasspath().from(indexerConfig);
                    task.getFeatureDirs().from(ext.getFeatureDir().map(List::of).orElse(List.of()));
                    task.getResourceDirs().from(sourceSets.named("test").map(ss -> ss.getResources().getSrcDirs()));
                    task.getFeatureUris().set(ext.getFeatureUris());
                    task.getClasspathPrefixes().set(ext.getClasspathPrefixes());
                    task.getParallel().set(ext.getParallel());
                    task.getOutputDir().set(testOut);
                });

        sourceSets.named("test", ss -> ss.getOutput().dir(Map.of("builtBy", indexTest), testOut));

        project.getTasks().withType(Test.class).matching(t -> t.getName().equals("test")).configureEach(test -> {
            test.dependsOn(indexTest);
            // The index's output holds tests only when it holds a specification: a module without features,
            // such as a step library, has no tests there, and Gradle would take it for tests it cannot find.
            Provider<Directory> testIndex = indexTest.flatMap(PickleFlowIndexTask::getOutputDir);
            test.setTestClassesDirs(test.getTestClassesDirs().plus(project.files((Callable<List<File>>) () -> {
                File dir = testIndex.get().getAsFile();
                return new File(dir, SPECIFICATION_SERVICE).isFile() ? List.of(dir) : List.of();
            }).builtBy(indexTest)));
        });
    }
}
