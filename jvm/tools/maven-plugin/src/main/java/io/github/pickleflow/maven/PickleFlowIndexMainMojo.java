package io.github.pickleflow.maven;

import io.github.pickleflow.indexer.PickleFlowIndexer;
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
 * Maven goal indexing compiled {@code main} classes into {@code META-INF/jandex.idx} and direct ASM bridges
 * so downstream modules can consume {@code @Glue(LIBRARY)} steps and converters across JVM languages.
 *
 * <p>It indexes a library: it reads no features, even ones among the main resources, and generates no specification,
 * so the jar does not run its features in every project using it.</p>
 *
 * @since 0.1.0
 */
@Mojo(
        name = "index-main",
        defaultPhase = LifecyclePhase.PROCESS_CLASSES,
        requiresDependencyResolution = ResolutionScope.COMPILE,
        threadSafe = true
)
@SuppressWarnings({"FieldCanBeLocal", "FieldMayBeFinal"}) // Maven injects @Parameter fields reflectively
public class PickleFlowIndexMainMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private @Nullable MavenProject project;

    @Parameter(property = "pickleflow.projectId")
    private @Nullable String projectId;

    @Parameter(defaultValue = "${project.build.outputDirectory}", required = true)
    private @Nullable File classesDirectory;

    @Parameter(defaultValue = "${project.build.outputDirectory}", required = true)
    private @Nullable File outputDirectory;

    @Parameter(property = "pickleflow.parallel", defaultValue = "true")
    private boolean parallel = true;

    /** Creates a new Mojo instance. */
    public PickleFlowIndexMainMojo() {}

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (project == null || classesDirectory == null || outputDirectory == null) {
            throw new MojoExecutionException("Maven project, classesDirectory, and outputDirectory are required");
        }
        String logicalProject = (projectId != null && !projectId.isBlank()
                ? projectId : project.getGroupId() + ":" + project.getArtifactId()) + ":lib";
        List<Path> classpath = new ArrayList<>();
        try {
            for (String entry : project.getCompileClasspathElements()) {
                if (!entry.isBlank()) {
                    classpath.add(Path.of(entry));
                }
            }
        } catch (Exception e) {
            throw new MojoExecutionException("Cannot resolve compile classpath", e);
        }
        PickleFlowIndexer.Options options = new PickleFlowIndexer.Options(
                logicalProject,
                List.of(classesDirectory.toPath()),
                outputDirectory.toPath(),
                classpath,
                List.of(),
                List.of(),
                parallel,
                List.of(),
                List.of()).asLibrary();

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(options);
        for (String warning : result.warnings()) {
            getLog().warn("PickleFlow: " + warning);
        }
        if (!result.success()) {
            StringBuilder msg = new StringBuilder("PickleFlow main indexing failed:");
            for (String error : result.errors()) {
                msg.append("\n  - ").append(error);
            }
            throw new MojoFailureException(msg.toString());
        }
    }
}
