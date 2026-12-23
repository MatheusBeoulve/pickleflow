package io.github.pickleflow.maven;

import io.github.pickleflow.indexer.PickleFlowIndexer;
import org.apache.maven.model.Resource;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Maven goal indexing compiled test classes and validating feature files with {@link PickleFlowIndexer}
 * (Java, Kotlin, Groovy, Scala) — no {@code javac} annotation processor and no {@code kapt}.
 *
 * <p>The features are the test resources', such as {@code src/test/resources/features/shop/cart.feature}, named by
 * their class path paths, unless {@code featureDirectories} names directories to read them from instead. What it
 * generates goes into the test class directory; the files a previous run generated there are removed first, so a
 * specification no longer generated does not stay behind and run.</p>
 *
 * <p>Unless the {@code index-main} goal indexed them as a library, the main classes are indexed with the tests, as
 * part of the same project: a tag, converter or glue class declared there counts as if declared among the tests.</p>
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
        if (featureDirectories != null) {
            for (File dir : featureDirectories) {
                featDirs.add(dir.toPath());
            }
        }
        List<Path> resourceDirs = new ArrayList<>();
        for (Resource resource : project.getTestResources()) {
            resourceDirs.add(Path.of(resource.getDirectory()));
        }
        List<Path> classesDirs = new ArrayList<>(List.of(classesDirectory.toPath()));
        Path mainClasses = Path.of(project.getBuild().getOutputDirectory());
        if (Files.isDirectory(mainClasses) && !Files.isRegularFile(mainClasses.resolve(PickleFlowIndexer.PROJECT_MARKER))) {
            classesDirs.add(mainClasses);
        }
        PickleFlowIndexer.Options options = new PickleFlowIndexer.Options(
                logicalProject,
                classesDirs,
                outputDirectory.toPath(),
                classpath,
                featDirs,
                classpathPrefixes != null ? classpathPrefixes : List.of(),
                parallel,
                List.of(),
                featureUris != null ? featureUris : List.of(),
                resourceDirs,
                false);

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
