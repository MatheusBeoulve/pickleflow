package io.github.pickleflow.it.consumer;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

/**
 * A sample project from {@code src/test/projects}, copied where a test builds it, with {@code @pickleflow.repo@} and
 * {@code @pickleflow.version@} set to the repository this build published to.
 */
final class SampleProject {

    private static final Set<String> TEMPLATES = Set.of("pom.xml", "build.gradle.kts", "settings.gradle.kts");

    private final Path dir;

    private SampleProject(Path dir) {
        this.dir = dir;
    }

    static SampleProject copy(String name, Path target) throws IOException {
        Path source = Path.of(System.getProperty("pickleflow.samples")).resolve(name);
        String repo = Path.of(System.getProperty("pickleflow.consumer.repo")).toUri().toString();
        String version = System.getProperty("pickleflow.version");
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path copied = target.resolve(source.relativize(file).toString());
                Files.createDirectories(copied.getParent());
                if (TEMPLATES.contains(file.getFileName().toString())) {
                    Files.writeString(copied, Files.readString(file)
                            .replace("@pickleflow.repo@", repo)
                            .replace("@pickleflow.version@", version));
                } else {
                    Files.copy(file, copied);
                }
            }
        }
        return new SampleProject(target);
    }

    /**
     * The JaCoCo agent the test run records coverage with, so the JVMs a sample build starts record into the same
     * file: absent when the test runs without one, as from an IDE.
     */
    static @Nullable String coverageAgent() {
        String agent = System.getProperty("pickleflow.coverage.agent");
        return agent == null || agent.isBlank() ? null : agent;
    }

    /**
     * The arguments that make a Gradle build of this project record coverage of PickleFlow's code, in the daemon
     * running the build (the plugin, the indexer) and in its test JVMs (the runners): none without an agent.
     *
     * @return the arguments to put before the tasks
     */
    List<String> gradleCoverageArguments() throws IOException {
        String agent = coverageAgent();
        if (agent == null) {
            return List.of();
        }
        Path properties = dir.resolve("gradle.properties");
        if (!Files.exists(properties)) {
            // Gradle's own daemon defaults, with the agent
            Files.writeString(properties, "org.gradle.jvmargs=-Xmx512m -XX:MaxMetaspaceSize=384m " + agent + "\n");
        }
        Path init = dir.resolve("pickleflow-coverage.init.gradle");
        if (!Files.exists(init)) {
            Files.writeString(init, "allprojects { tasks.withType(Test).configureEach { jvmArgs('" + agent + "') } }\n");
        }
        return List.of("--init-script", init.toString());
    }

    /**
     * A directory the sample builds of one tool keep their downloads in from one run to the next, so that they get
     * from Maven Central only what changed: CI caches it.
     */
    static Path downloads(String tool) {
        return Path.of(System.getProperty("pickleflow.downloads")).resolve(tool);
    }

    Path dir() {
        return dir;
    }

    Path file(String relative) {
        return dir.resolve(relative);
    }

    void append(String relative, String text) throws IOException {
        Files.writeString(file(relative), Files.readString(file(relative)) + text);
    }

    void replace(String relative, String from, String to) throws IOException {
        String content = Files.readString(file(relative));
        if (!content.contains(from)) {
            throw new IllegalArgumentException(relative + " does not contain " + from);
        }
        Files.writeString(file(relative), content.replace(from, to));
    }

    /** The text of every XML report in a directory, or nothing when there is none. */
    String reports(String relativeDir) throws IOException {
        Path reports = file(relativeDir);
        if (!Files.isDirectory(reports)) {
            return "";
        }
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.list(reports)) {
            for (Path xml : files.filter(p -> p.toString().endsWith(".xml")).sorted().toList()) {
                all.append(Files.readString(xml, StandardCharsets.UTF_8));
            }
        }
        return all.toString();
    }

    List<String> jarEntries(String relativeJar) throws IOException {
        List<String> entries = new ArrayList<>();
        try (JarFile jar = new JarFile(file(relativeJar).toFile())) {
            jar.stream().map(JarEntry::getName).forEach(entries::add);
        }
        return entries;
    }

    /**
     * Writes a jar like one an older or newer PickleFlow built: it says it holds glue, and its index is in a format
     * this one cannot read.
     */
    void writeGlueJarFromAnotherVersion(String relativeJar) {
        try {
            Files.createDirectories(file(relativeJar).getParent());
            try (OutputStream out = Files.newOutputStream(file(relativeJar));
                 JarOutputStream jar = new JarOutputStream(out)) {
                jar.putNextEntry(new JarEntry("META-INF/pickleflow/project.txt"));
                jar.write("loans-steps\n".getBytes(StandardCharsets.UTF_8));
                jar.putNextEntry(new JarEntry("META-INF/jandex.idx"));
                jar.write(new byte[] {(byte) 0xBA, (byte) 0xBE, 0x1F, 0x15, 99, 0, 0, 0});
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
