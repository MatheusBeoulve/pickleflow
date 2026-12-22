package io.pickleflow.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.testing.Test;

import java.util.List;
import java.util.Set;

/**
 * Gradle plugin running PickleFlow's polyglot Jandex+ASM indexer over compiled JVM bytecode
 * (Java, Kotlin, Groovy, Scala) with no {@code javac} annotation processor and no {@code kapt}.
 *
 * @since 0.1.0
 */
public final class PickleFlowPlugin implements Plugin<Project> {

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
        ext.getFeatureDir().convention(project.getLayout().getProjectDirectory().dir("src/test/resources/features"));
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
                    task.getClassesDirs().from(sourceSets.named("main").map(ss -> ss.getOutput().getClassesDirs()));
                    task.getDependencyClasspath().from(project.getConfigurations().named("compileClasspath"));
                    task.getIndexerClasspath().from(indexerConfig);
                    task.getParallel().set(ext.getParallel());
                    task.getOutputDir().set(mainOut);
                });

        project.getTasks().withType(Jar.class).matching(t -> t.getName().equals("jar")).configureEach(jar -> {
            jar.dependsOn(indexMain);
            jar.from(indexMain.flatMap(PickleFlowIndexTask::getOutputDir), spec -> {
                spec.exclude("META-INF/services/io.pickleflow.platform.api.ExecutableSpecification");
                spec.exclude("pickleflow/specification/**");
            });
        });

        TaskProvider<PickleFlowIndexTask> indexTest = project.getTasks()
                .register("indexTestPickleFlow", PickleFlowIndexTask.class, task -> {
                    task.setGroup("verification");
                    task.setDescription("Indexes compiled test classes and validates feature files with Jandex+ASM.");
                    task.dependsOn(project.getTasks().matching(t -> TEST_COMPILERS.contains(t.getName())));
                    task.dependsOn(indexMain);
                    task.getProjectId().set(ext.getProjectId());
                    task.getClassesDirs().from(sourceSets.named("test").map(ss -> ss.getOutput().getClassesDirs()));
                    task.getDependencyClasspath().from(
                            project.getConfigurations().named("testRuntimeClasspath"),
                            indexMain.flatMap(PickleFlowIndexTask::getOutputDir));
                    task.getIndexerClasspath().from(indexerConfig);
                    task.getFeatureDirs().from(ext.getFeatureDir());
                    task.getFeatureUris().set(ext.getFeatureUris());
                    task.getClasspathPrefixes().set(ext.getClasspathPrefixes());
                    task.getParallel().set(ext.getParallel());
                    task.getOutputDir().set(testOut);
                });

        project.getTasks().withType(Test.class).matching(t -> t.getName().equals("test")).configureEach(test -> {
            test.dependsOn(indexTest);
            test.setTestClassesDirs(test.getTestClassesDirs()
                    .plus(project.files(indexTest.flatMap(PickleFlowIndexTask::getOutputDir))));
            test.setClasspath(project.files(
                    indexTest.flatMap(PickleFlowIndexTask::getOutputDir),
                    indexMain.flatMap(PickleFlowIndexTask::getOutputDir)).plus(test.getClasspath()));
        });
    }
}
