package io.github.pickleflow.gradle;

import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.testing.Test;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the plugin sets up on a project, before any task runs: the sample builds of the consumer integration test run
 * the tasks themselves.
 */
class PickleFlowPluginTest {

    @org.junit.jupiter.api.Test
    void aProjectWithoutJavaGetsTheExtensionAndTheIndexerConfigurationOnly(@TempDir Path dir) {
        Project project = ProjectBuilder.builder().withProjectDir(dir.toFile()).withName("plain").build();
        project.getPluginManager().apply(PickleFlowPlugin.class);

        PickleFlowExtension ext = project.getExtensions().getByType(PickleFlowExtension.class);
        assertThat(ext.getProjectId().get()).isEqualTo(":");
        assertThat(ext.getIndexMain().get()).isFalse();
        assertThat(ext.getParallel().get()).isTrue();
        assertThat(ext.getFeatureUris().get()).isEmpty();
        assertThat(ext.getClasspathPrefixes().get()).isEmpty();
        assertThat(project.getConfigurations().getByName("pickleflowIndexer").isCanBeResolved()).isTrue();
        assertThat(project.getConfigurations().getByName("pickleflowIndexer").isCanBeConsumed()).isFalse();
        // run from its own build, the plugin has no manifest version to add the indexer by
        assertThat(project.getConfigurations().getByName("pickleflowIndexer").getDependencies()).isEmpty();
        assertThat(project.getTasks().findByName("indexTestPickleFlow")).isNull();
        assertThat(project.getTasks().findByName("indexMainPickleFlow")).isNull();
    }

    @org.junit.jupiter.api.Test
    void indexesTheTestsAndNotTheMainClassesByDefault(@TempDir Path dir) {
        Project project = javaProject(dir);
        PickleFlowExtension ext = project.getExtensions().getByType(PickleFlowExtension.class);
        ext.getProjectId().set("loans");
        ext.getFeatureUris().set(List.of("classpath:features"));
        ext.getClasspathPrefixes().set(List.of("com.example"));
        ext.getParallel().set(false);

        PickleFlowIndexTask indexTest = (PickleFlowIndexTask) project.getTasks().getByName("indexTestPickleFlow");
        PickleFlowIndexTask indexMain = (PickleFlowIndexTask) project.getTasks().getByName("indexMainPickleFlow");

        assertThat(indexTest.getProjectId().get()).isEqualTo("loans");
        assertThat(indexTest.getLibrary().get()).isFalse();
        assertThat(indexTest.getFeatureUris().get()).containsExactly("classpath:features");
        assertThat(indexTest.getClasspathPrefixes().get()).containsExactly("com.example");
        assertThat(indexTest.getParallel().get()).isFalse();
        assertThat(indexTest.getOutputDir().get().getAsFile())
                .isEqualTo(project.getLayout().getBuildDirectory().dir("generated/pickleflow/test").get().getAsFile());
        assertThat(indexMain.getProjectId().get()).isEqualTo("loans:lib");
        assertThat(indexMain.getLibrary().get()).isTrue();
        assertThat(indexMain.getOnlyIf().isSatisfiedBy(indexMain)).isFalse();

        // the main classes are the tests' project too, as if declared among the tests
        File mainClasses = sourceSets(project).getByName("main").getOutput().getClassesDirs().getFiles().iterator().next();
        assertThat(indexTest.getClassesDirs().getFiles()).contains(mainClasses);
        assertThat(outputDirs(project, "main")).isEmpty();
        assertThat(outputDirs(project, "test")).contains(indexTest.getOutputDir().get().getAsFile());

        Test test = (Test) project.getTasks().getByName("test");
        assertThat(dependencies(test)).contains("indexTestPickleFlow");
        assertThat(dependencies(indexTest)).contains("indexMainPickleFlow", "compileTestJava");
        assertThat(dependencies(indexMain)).contains("compileJava");
    }

    @org.junit.jupiter.api.Test
    void indexesTheMainClassesAsALibraryOfTheirOwnWhenAsked(@TempDir Path dir) {
        Project project = javaProject(dir);
        PickleFlowExtension ext = project.getExtensions().getByType(PickleFlowExtension.class);
        ext.getIndexMain().set(true);
        ext.getProjectId().set("loans");

        PickleFlowIndexTask indexTest = (PickleFlowIndexTask) project.getTasks().getByName("indexTestPickleFlow");
        PickleFlowIndexTask indexMain = (PickleFlowIndexTask) project.getTasks().getByName("indexMainPickleFlow");

        assertThat(indexMain.getOnlyIf().isSatisfiedBy(indexMain)).isTrue();
        assertThat(indexMain.getProjectId().get()).isEqualTo("loans:lib");
        File mainClasses = sourceSets(project).getByName("main").getOutput().getClassesDirs().getFiles().iterator().next();
        assertThat(indexTest.getClassesDirs().getFiles()).doesNotContain(mainClasses);
        assertThat(outputDirs(project, "main")).containsExactly(indexMain.getOutputDir().get().getAsFile());
    }

    @org.junit.jupiter.api.Test
    void runsTheIndexAsTestsOnlyOnceItHoldsASpecification(@TempDir Path dir) throws IOException {
        Project project = javaProject(dir);
        Test test = (Test) project.getTasks().getByName("test");
        File index = project.getLayout().getBuildDirectory().dir("generated/pickleflow/test").get().getAsFile();

        assertThat(test.getTestClassesDirs().getFiles()).doesNotContain(index);

        Path service = index.toPath().resolve("META-INF/services/io.github.pickleflow.platform.api.ExecutableSpecification");
        Files.createDirectories(service.getParent());
        Files.writeString(service, "pickleflow.Specification\n");

        assertThat(test.getTestClassesDirs().getFiles()).contains(index);
    }

    @org.junit.jupiter.api.Test
    void readsTheFeatureDirectoriesThatExistAndTheFeaturesAmongTheResources(@TempDir Path dir) throws IOException {
        Project project = javaProject(dir);
        Path features = Files.createDirectories(dir.resolve("specs"));
        Path resources = Files.createDirectories(dir.resolve("src/test/resources/features"));
        Files.writeString(resources.resolve("loans.feature"), "Feature: Loans\n");
        Files.writeString(resources.resolve("notes.txt"), "not a feature\n");
        project.getExtensions().getByType(PickleFlowExtension.class).getFeatureDir().set(features.toFile());

        PickleFlowIndexTask indexTest = (PickleFlowIndexTask) project.getTasks().getByName("indexTestPickleFlow");

        assertThat(indexTest.getFeatureDirLocations()).containsExactly(features.toFile().getAbsolutePath());
        assertThat(indexTest.getResourceFeatures().getFiles()).extracting(File::getName).containsExactly("loans.feature");

        Files.delete(features);
        assertThat(indexTest.getFeatureDirLocations()).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void leavesTheGeneratedListOutOfTheJar(@TempDir Path dir) {
        Project project = javaProject(dir);
        Jar jar = (Jar) project.getTasks().getByName("jar");

        assertThat(jar.getExcludes()).contains("META-INF/pickleflow/generated.txt");
    }

    private static Project javaProject(Path dir) {
        Project project = ProjectBuilder.builder().withProjectDir(dir.toFile()).withName("loans").build();
        project.getPluginManager().apply("java");
        project.getPluginManager().apply(PickleFlowPlugin.class);
        return project;
    }

    private static SourceSetContainer sourceSets(Project project) {
        return project.getExtensions().getByType(SourceSetContainer.class);
    }

    /** The directories a source set's output adds besides its classes and resources. */
    private static Set<File> outputDirs(Project project, String sourceSet) {
        return sourceSets(project).getByName(sourceSet).getOutput().getDirs().getFiles();
    }

    private static Set<String> dependencies(Task task) {
        return task.getTaskDependencies().getDependencies(task).stream().map(Task::getName)
                .collect(Collectors.toSet());
    }
}
