package io.github.pickleflow.it.consumer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The sample projects, built with Maven and the published PickleFlow plugin as their teams would build them. */
class MavenConsumerErgonomicsTest {

    private static final Path LOCAL_REPOSITORY = SampleProject.downloads("maven");

    @BeforeAll
    static void mavenIsInstalled() throws IOException {
        assumeTrue(isMavenAvailable(), "Maven (mvn) is not installed on PATH");
        // The local repository outlives the run, and Maven would keep the PickleFlow snapshots an earlier run copied
        // there: this run's builds get the ones it published.
        deleteRecursively(LOCAL_REPOSITORY.resolve("io/github/pickleflow"));
    }

    @Test
    void aProjectRunsItsFeaturesAndForgetsThemWhenTheyMoveAway(@TempDir Path dir)
            throws IOException, InterruptedException {
        SampleProject loans = SampleProject.copy("library-loans", dir);

        mvn(loans, "test");

        assertThat(loans.reports("target/surefire-reports"))
                .contains("A loan lasts three weeks", "A returned book goes back on the shelf")
                .contains("failures=\"0\"");
        Path services = loans.file(
                "target/test-classes/META-INF/services/io.github.pickleflow.platform.api.ExecutableSpecification");
        assertThat(services).isRegularFile();

        // The team moves its features to another module, and builds again without a clean.
        deleteRecursively(loans.file("src/test/resources/features"));
        deleteRecursively(loans.file("target/surefire-reports"));

        mvn(loans, "test");

        assertThat(services).doesNotExist();
        assertThat(loans.file("target/test-classes/pickleflow/specification")).doesNotExist();
        assertThat(loans.reports("target/surefire-reports")).doesNotContain("A loan lasts three weeks");
    }

    @Test
    void aStepLibraryShipsItsGlueAndTheAcceptanceTestsUseIt(@TempDir Path dir)
            throws IOException, InterruptedException {
        SampleProject lending = SampleProject.copy("lending-library", dir);

        mvn(lending, "verify");

        assertThat(lending.jarEntries("loans-testkit/target/loans-testkit-1.0.0-SNAPSHOT.jar"))
                .contains("META-INF/jandex.idx", "META-INF/pickleflow/project.txt",
                        "com/example/loans/testkit/LoanSteps__PickleFlow.class",
                        "features/examples/borrowing.feature")
                .noneMatch(entry -> entry.startsWith("META-INF/services/io.github.pickleflow.")
                        || entry.startsWith("pickleflow/specification/"));
        // @Branch is declared in the acceptance module's own main classes, which nothing publishes.
        assertThat(lending.reports("acceptance-tests/target/surefire-reports"))
                .contains("A member borrows a book at the branch", "The branch catalog lists new loans")
                .contains("failures=\"0\"")
                .doesNotContain("A loan lasts three weeks");
    }

    private static void mvn(SampleProject project, String goal) throws IOException, InterruptedException {
        String agent = SampleProject.coverageAgent();
        List<String> command = new ArrayList<>(List.of("mvn", "--batch-mode", "-Dmaven.repo.local=" + LOCAL_REPOSITORY));
        if (agent != null) {
            // coverage of PickleFlow's code in Surefire's JVM (the runners); MAVEN_OPTS gives it Maven's (the plugin)
            command.add("-DargLine=" + agent);
        }
        command.add(goal);
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(project.dir().toFile())
                .redirectErrorStream(true);
        if (agent != null) {
            builder.environment().put("MAVEN_OPTS", agent);
        }
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean finished = process.waitFor(10, TimeUnit.MINUTES);
        assertThat(finished).as("mvn %s timed out:%n%s", goal, output).isTrue();
        assertThat(process.exitValue()).as("mvn %s failed:%n%s", goal, output).isZero();
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> files = Files.walk(path)) {
            for (Path file : files.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.delete(file);
            }
        }
    }

    private static boolean isMavenAvailable() {
        try {
            Process process = new ProcessBuilder("mvn", "--version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
