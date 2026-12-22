package io.pickleflow.maven;

import io.pickleflow.indexer.PickleFlowIndexer;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Maven goal indexing compiled test classes and validating feature files with {@link PickleFlowIndexer}
 * (Java, Kotlin, Groovy, Scala) — no {@code javac} annotation processor and no {@code kapt}.
 *
 * @since 0.1.0
 */
@Mojo(
        name = "index",
        defaultPhase = LifecyclePhase.PROCESS_TEST_CLASSES,
        requiresDependencyResolution = ResolutionScope.TEST,
        threadSafe = true
)
@SuppressWarnings({"FieldCanBeLocal", "FieldMayBeFinal"}) // Maven injects @Parameter fields reflectively
public class PickleFlowIndexMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private @Nullable MavenProject project;

    @Parameter(property = "pickleflow.projectId")
    private @Nullable String projectId;

    @Parameter(defaultValue = "${project.build.testOutputDirectory}", required = true)
    private @Nullable File classesDirectory;

    @Parameter(defaultValue = "${project.build.testOutputDirectory}", required = true)
    private @Nullable File outputDirectory;

    @SuppressWarnings("MismatchedQueryAndUpdateOfCollection") // populated reflectively by Maven
    @Parameter(property = "pickleflow.features")
    private @Nullable List<File> featureDirectories;

    @Parameter(property = "pickleflow.featureUris")
    private @Nullable List<String> featureUris;

    @Parameter(property = "pickleflow.classpathPrefixes")
    private @Nullable List<String> classpathPrefixes;

    @Parameter(property = "pickleflow.parallel", defaultValue = "true")
    private boolean parallel = true;

    /** Creates a new Mojo instance. */
    public PickleFlowIndexMojo() {}

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (project == null || classesDirectory == null || outputDirectory == null) {
            throw new MojoExecutionException("Maven project, classesDirectory, and outputDirectory are required");
        }
        String logicalProject = projectId != null && !projectId.isBlank()
                ? projectId : project.getGroupId() + ":" + project.getArtifactId();
        List<Path> classpath = new ArrayList<>();
        try {
            for (String entry : project.getTestClasspathElements()) {
                if (!entry.isBlank()) {
                    classpath.add(Path.of(entry));
                }
            }
        } catch (Exception e) {
            throw new MojoExecutionException("Cannot resolve test classpath", e);
        }
        List<Path> featDirs = new ArrayList<>();
        if (featureDirectories != null && !featureDirectories.isEmpty()) {
            for (File dir : featureDirectories) {
                featDirs.add(dir.toPath());
            }
        } else {
            File defaultDir = new File(project.getBasedir(), "src/test/resources/features");
            if (defaultDir.isDirectory()) {
                featDirs.add(defaultDir.toPath());
            }
        }
        PickleFlowIndexer.Options options = new PickleFlowIndexer.Options(
                logicalProject,
                List.of(classesDirectory.toPath()),
                outputDirectory.toPath(),
                classpath,
                featDirs,
                classpathPrefixes != null ? classpathPrefixes : List.of(),
                parallel,
                List.of(),
                featureUris != null ? featureUris : List.of());

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(options);
        for (String warning : result.warnings()) {
            getLog().warn("PickleFlow: " + warning);
        }
        if (!result.success()) {
            StringBuilder msg = new StringBuilder("PickleFlow indexing failed:");
            for (String error : result.errors()) {
                msg.append("\n  - ").append(error);
            }
            throw new MojoFailureException(msg.toString());
        }
    }
}
