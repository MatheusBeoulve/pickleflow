package io.github.pickleflow.maven;

import io.github.pickleflow.indexer.PickleFlowIndexer;
import org.apache.maven.model.Resource;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The goals on a project of their own, their parameters set as Maven sets them: the consumer integration test runs them
 * in real Maven builds, when Maven is installed.
 */
class PickleFlowMojosTest {

    @Test
    void bothGoalsNeedTheProjectAndItsDirectories() {
        assertThatThrownBy(() -> new PickleFlowIndexMojo().execute())
                .isInstanceOf(MojoExecutionException.class)
                .hasMessageContaining("classesDirectory");
        assertThatThrownBy(() -> new PickleFlowIndexMainMojo().execute())
                .isInstanceOf(MojoExecutionException.class)
                .hasMessageContaining("classesDirectory");
    }

    @Test
    void indexesTheMainClassesAsALibraryNamedByTheProjectsCoordinates(@TempDir Path dir) throws Exception {
        MavenProject project = project(dir);
        Path classes = Files.createDirectories(dir.resolve("target/classes"));

        PickleFlowIndexMainMojo mojo = new PickleFlowIndexMainMojo();
        set(mojo, "project", project);
        set(mojo, "classesDirectory", classes.toFile());
        set(mojo, "outputDirectory", classes.toFile());
        set(mojo, "parallel", false);
        mojo.execute();

        assertThat(classes.resolve(PickleFlowIndexer.PROJECT_MARKER)).content().contains("com.example:loans:lib");
    }

    @Test
    void namesTheLibraryByTheProjectIdWhenGiven(@TempDir Path dir) throws Exception {
        MavenProject project = project(dir);
        Path classes = Files.createDirectories(dir.resolve("target/classes"));

        PickleFlowIndexMainMojo mojo = new PickleFlowIndexMainMojo();
        set(mojo, "project", project);
        set(mojo, "projectId", "lending");
        set(mojo, "classesDirectory", classes.toFile());
        set(mojo, "outputDirectory", classes.toFile());
        mojo.execute();

        assertThat(classes.resolve(PickleFlowIndexer.PROJECT_MARKER)).content().contains("lending:lib");
    }

    @Test
    void failsTheBuildWithEveryErrorOfTheFeatures(@TempDir Path dir) throws Exception {
        MavenProject project = project(dir);
        Path testClasses = Files.createDirectories(dir.resolve("target/test-classes"));
        Path features = Files.createDirectories(dir.resolve("src/test/resources/features"));
        Files.writeString(features.resolve("loans.feature"), """
                # language: zz
                Feature: Loans
                """);
        Resource resources = new Resource();
        resources.setDirectory(dir.resolve("src/test/resources").toString());
        project.getBuild().setTestResources(List.of(resources));

        PickleFlowIndexMojo mojo = indexMojo(project, testClasses);

        assertThatThrownBy(mojo::execute)
                .isInstanceOf(MojoFailureException.class)
                .hasMessageStartingWith("PickleFlow indexing failed:\n  - ")
                .hasMessageContaining("zz");
    }

    @Test
    void readsFeaturesFromTheDirectoriesNamedInsteadOfTheResources(@TempDir Path dir) throws Exception {
        MavenProject project = project(dir);
        Path testClasses = Files.createDirectories(dir.resolve("target/test-classes"));
        Path specs = Files.createDirectories(dir.resolve("specs"));
        Files.writeString(specs.resolve("empty.feature"), "Feature: Nothing to run yet\n");

        PickleFlowIndexMojo mojo = indexMojo(project, testClasses);
        set(mojo, "featureDirectories", List.of(specs.toFile()));
        set(mojo, "projectId", "loans-tests");
        set(mojo, "featureUris", List.of());
        set(mojo, "classpathPrefixes", List.of("com.example"));
        mojo.execute();

        assertThat(testClasses.resolve(PickleFlowIndexer.PROJECT_MARKER)).content().contains("loans-tests");
    }

    @Test
    void indexesTheMainClassesWithTheTestsUnlessIndexedAsALibrary(@TempDir Path dir) throws Exception {
        MavenProject project = project(dir);
        Path testClasses = Files.createDirectories(dir.resolve("target/test-classes"));
        Path mainClasses = Files.createDirectories(dir.resolve("target/classes"));
        // a class file that is no class: indexed, it fails the run
        Files.write(mainClasses.resolve("Broken.class"), new byte[] {1, 2, 3});

        assertThatThrownBy(indexMojo(project, testClasses)::execute).isInstanceOf(RuntimeException.class);

        Path marker = mainClasses.resolve(PickleFlowIndexer.PROJECT_MARKER);
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "com.example:loans:lib\n");
        Files.deleteIfExists(testClasses.resolve(PickleFlowIndexer.PROJECT_MARKER));
        indexMojo(project, testClasses).execute();
        assertThat(testClasses.resolve(PickleFlowIndexer.PROJECT_MARKER)).content().contains("com.example:loans");
    }

    private static PickleFlowIndexMojo indexMojo(MavenProject project, Path testClasses) throws Exception {
        PickleFlowIndexMojo mojo = new PickleFlowIndexMojo();
        set(mojo, "project", project);
        set(mojo, "classesDirectory", testClasses.toFile());
        set(mojo, "outputDirectory", testClasses.toFile());
        set(mojo, "parallel", false);
        return mojo;
    }

    private static MavenProject project(Path dir) throws IOException {
        MavenProject project = new MavenProject();
        project.setGroupId("com.example");
        project.setArtifactId("loans");
        project.setVersion("1.0.0");
        project.setFile(dir.resolve("pom.xml").toFile());
        project.getBuild().setDirectory(dir.resolve("target").toString());
        project.getBuild().setOutputDirectory(dir.resolve("target/classes").toString());
        project.getBuild().setTestOutputDirectory(dir.resolve("target/test-classes").toString());
        Files.createDirectories(dir.resolve("target"));
        return project;
    }

    /** Sets a goal's parameter as Maven does: into its field. */
    private static void set(AbstractMojo mojo, String parameter, Object value) throws ReflectiveOperationException {
        Field field = mojo.getClass().getDeclaredField(parameter);
        field.setAccessible(true);
        field.set(mojo, value instanceof File file ? file.getAbsoluteFile() : value);
    }
}
