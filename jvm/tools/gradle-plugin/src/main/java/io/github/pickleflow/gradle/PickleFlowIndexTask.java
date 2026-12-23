package io.github.pickleflow.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileTree;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

import javax.inject.Inject;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Cacheable Gradle task executing {@code io.github.pickleflow.indexer.PickleFlowIndexer} inside an isolated worker.
 *
 * @since 0.1.0
 */
@CacheableTask
public abstract class PickleFlowIndexTask extends DefaultTask {

    /** Creates a new task instance. */
    @Inject
    public PickleFlowIndexTask() {}

    /** @return Gradle worker executor for isolated classloader execution */
    @Inject
    protected abstract WorkerExecutor getWorkerExecutor();

    /** @return logical project identifier */
    @Input
    public abstract Property<String> getProjectId();

    /** @return compiled {@code .class} directories to index */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getClassesDirs();

    /** @return dependency classpath entries (jars/dirs) */
    @Classpath
    public abstract ConfigurableFileCollection getDependencyClasspath();

    /** @return classpath holding {@code pickleflow-indexer} and optional SPI providers */
    @Classpath
    public abstract ConfigurableFileCollection getIndexerClasspath();

    /**
     * @return explicit feature directories, read from where they are when the tests run; leave empty to find the
     *         features among {@link #getResourceDirs() the resources}
     */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    @Optional
    public abstract ConfigurableFileCollection getFeatureDirs();

    /**
     * The generated specification reads an explicit feature directory from its absolute path, so that path is part of
     * the output: a build cache entry made in another checkout would point to a directory missing here.
     *
     * @return the absolute paths of the explicit feature directories
     */
    @Input
    public List<String> getFeatureDirLocations() {
        return existingDirs(getFeatureDirs());
    }

    /** @return the source directories copied to the class path, where features are found by default */
    @Internal
    public abstract ConfigurableFileCollection getResourceDirs();

    /** @return the {@code .feature} files among {@link #getResourceDirs() the resources} */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getResourceFeatures() {
        return getResourceDirs().getAsFileTree().matching(files -> files.include("**/*.feature"));
    }

    /**
     * @return whether the classes are a library's: its glue is indexed for the projects using it, and no features are
     *         read and no specification is generated, so none ships in its jar
     */
    @Input
    @Optional
    public abstract Property<Boolean> getLibrary();

    /** @return optional non-file feature URIs handled by {@code FeatureSource} SPI */
    @Input
    @Optional
    public abstract ListProperty<String> getFeatureUris();

    /** @return optional classpath prefixes for auto-discovered features */
    @Input
    @Optional
    public abstract ListProperty<String> getClasspathPrefixes();

    /** @return whether to parse/check features in parallel */
    @Input
    @Optional
    public abstract Property<Boolean> getParallel();

    /** @return output directory receiving Jandex index, ASM classes, and JSON metadata */
    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    /** Submits indexing work to an isolated classloader worker. */
    @TaskAction
    public void index() {
        File out = getOutputDir().get().getAsFile();
        deleteRecursively(out.toPath());
        if (!out.mkdirs() && !out.isDirectory()) {
            throw new GradleException("Cannot create PickleFlow output directory: " + out);
        }

        WorkQueue queue = getWorkerExecutor().classLoaderIsolation(spec ->
                spec.getClasspath().from(getIndexerClasspath()));
        queue.submit(IndexWorkAction.class, params -> {
            params.getProjectId().set(getProjectId());
            params.getClassesDirs().set(existingDirs(getClassesDirs()));
            params.getDependencyClasspath().set(allPaths(getDependencyClasspath()));
            params.getFeatureDirs().set(existingDirs(getFeatureDirs()));
            params.getResourceDirs().set(existingDirs(getResourceDirs()));
            params.getLibrary().set(getLibrary().getOrElse(false));
            params.getFeatureUris().set(getFeatureUris().getOrElse(List.of()));
            params.getClasspathPrefixes().set(getClasspathPrefixes().getOrElse(List.of()));
            params.getParallel().set(getParallel().getOrElse(true));
            params.getOutputDir().set(out.getAbsolutePath());
        });
    }

    private static List<String> existingDirs(ConfigurableFileCollection files) {
        List<String> dirs = new ArrayList<>();
        for (File file : files.getFiles()) {
            if (file.isDirectory()) {
                dirs.add(file.getAbsolutePath());
            }
        }
        return dirs;
    }

    private static List<String> allPaths(ConfigurableFileCollection files) {
        List<String> paths = new ArrayList<>();
        for (File file : files.getFiles()) {
            paths.add(file.getAbsolutePath());
        }
        return paths;
    }

    private static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            List<Path> entries = stream.sorted((a, b) -> b.compareTo(a)).toList();
            for (Path entry : entries) {
                Files.deleteIfExists(entry);
            }
        } catch (Exception e) {
            throw new GradleException("Failed to clean output directory: " + root, e);
        }
    }

    /** Serializable work parameters for {@link IndexWorkAction}. */
    public interface IndexParameters extends WorkParameters {
        /** @return project ID */
        Property<String> getProjectId();

        /** @return compiled class directories */
        ListProperty<String> getClassesDirs();

        /** @return dependency classpath entries */
        ListProperty<String> getDependencyClasspath();

        /** @return feature directories */
        ListProperty<String> getFeatureDirs();

        /** @return feature URIs */
        ListProperty<String> getFeatureUris();

        /** @return resource directories */
        ListProperty<String> getResourceDirs();

        /** @return whether the classes are a library's */
        Property<Boolean> getLibrary();

        /** @return classpath prefixes */
        ListProperty<String> getClasspathPrefixes();

        /** @return parallel mode */
        Property<Boolean> getParallel();

        /** @return output directory */
        Property<String> getOutputDir();
    }

    /** Isolated worker action invoking {@code PickleFlowIndexer.run(Options)}. */
    public abstract static class IndexWorkAction implements WorkAction<IndexParameters> {

        private static final Logger LOGGER = Logging.getLogger(PickleFlowIndexTask.class);

        /** Creates a new worker action. */
        @Inject
        public IndexWorkAction() {}

        @Override
        public void execute() {
            IndexParameters params = getParameters();
            try {
                ClassLoader loader = IndexWorkAction.class.getClassLoader();
                Class<?> indexerClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer");
                Class<?> optionsClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer$Options");
                Class<?> resultClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer$Result");

                Constructor<?> ctor = optionsClass.getConstructor(
                        String.class, List.class, Path.class, List.class, List.class,
                        List.class, boolean.class, List.class, List.class, List.class, boolean.class);
                Object options = ctor.newInstance(
                        params.getProjectId().get(),
                        params.getClassesDirs().get().stream().map(Path::of).toList(),
                        Path.of(params.getOutputDir().get()),
                        params.getDependencyClasspath().get().stream().map(Path::of).toList(),
                        params.getFeatureDirs().get().stream().map(Path::of).toList(),
                        params.getClasspathPrefixes().get(),
                        params.getParallel().get(),
                        List.of(),
                        params.getFeatureUris().get(),
                        params.getResourceDirs().get().stream().map(Path::of).toList(),
                        params.getLibrary().get());

                Method runMethod = indexerClass.getMethod("run", optionsClass);
                Object result = runMethod.invoke(null, options);

                List<?> warnings = (List<?>) resultClass.getMethod("warnings").invoke(result);
                for (Object warning : warnings) {
                    LOGGER.warn("PickleFlow: {}", warning);
                }
                boolean success = (Boolean) resultClass.getMethod("success").invoke(result);
                if (!success) {
                    List<?> errors = (List<?>) resultClass.getMethod("errors").invoke(result);
                    StringBuilder message = new StringBuilder("PickleFlow indexing failed:");
                    for (Object error : errors) {
                        message.append("\n  - ").append(error);
                    }
                    throw new GradleException(message.toString());
                }
            } catch (GradleException e) {
                throw e;
            } catch (Exception e) {
                throw new GradleException("Failed to execute PickleFlowIndexer", e);
            }
        }
    }
}
