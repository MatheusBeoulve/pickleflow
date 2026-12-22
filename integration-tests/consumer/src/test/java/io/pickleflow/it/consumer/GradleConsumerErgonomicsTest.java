package io.pickleflow.it.consumer;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The sample projects, built with Gradle and the published PickleFlow plugin as their teams would build them. */
class GradleConsumerErgonomicsTest {

    @Test
    void aProjectRunsItsFeaturesAndFailsWhenOneDoes(@TempDir Path dir) throws IOException {
        SampleProject loans = SampleProject.copy("library-loans", dir);

        BuildResult passing = gradle(loans, "test").build();

        assertThat(outcome(passing, ":test")).isEqualTo(TaskOutcome.SUCCESS);
        assertThat(loans.reports("build/test-results/pickleflow"))
                .contains("A loan lasts three weeks", "Members hold at most three books",
                        "A returned book goes back on the shelf")
                .contains("failures=\"0\"");

        loans.replace("src/test/resources/features/loans/borrowing.feature", "2026-03-23", "2026-03-30");

        BuildResult failing = gradle(loans, "test").buildAndFail();

        assertThat(outcome(failing, ":test")).isEqualTo(TaskOutcome.FAILED);
        assertThat(loans.reports("build/test-results/pickleflow"))
                .contains("Dune is due back on 2026-03-23, not 2026-03-30");
    }

    @Test
    void anotherCheckoutReusesTheIndexFromTheBuildCache(@TempDir Path dir) throws IOException {
        Path cache = dir.resolve("build-cache");
        SampleProject alice = SampleProject.copy("library-loans", dir.resolve("home/alice/library-loans"));
        SampleProject agent = SampleProject.copy("library-loans", dir.resolve("ci/agent-7/work/library-loans"));
        for (SampleProject checkout : new SampleProject[] {alice, agent}) {
            checkout.append("settings.gradle.kts", """

                    buildCache {
                        local {
                            directory = file("%s")
                        }
                    }
                    """.formatted(cache.toString().replace("\\", "/")));
        }

        gradle(alice, "test", "--build-cache").build();
        BuildResult fromCache = gradle(agent, "test", "--build-cache").build();

        assertThat(outcome(fromCache, ":indexTestPickleFlow")).isEqualTo(TaskOutcome.FROM_CACHE);

        // The cached index must work where it was not made: the specification reads the agent's features.
        BuildResult rerun = gradle(agent, "test", "--rerun", "--build-cache").build();

        assertThat(outcome(rerun, ":test")).isEqualTo(TaskOutcome.SUCCESS);
        assertThat(agent.reports("build/test-results/pickleflow"))
                .contains("A loan lasts three weeks", "A returned book goes back on the shelf")
                .contains("failures=\"0\"");
    }

    @Test
    void aSpringBootProjectInjectsItsBeansIntoSteps(@TempDir Path dir) throws IOException {
        SampleProject catalog = SampleProject.copy("catalog-search", dir);

        BuildResult result = gradle(catalog, "test").build();

        assertThat(outcome(result, ":test")).isEqualTo(TaskOutcome.SUCCESS);
        assertThat(catalog.reports("build/test-results/pickleflow"))
                .contains("Results come a page at a time", "Searching ignores case")
                .contains("failures=\"0\"");
    }

    @Test
    void aStepLibraryShipsItsGlueAndTheAcceptanceTestsUseIt(@TempDir Path dir) throws IOException {
        SampleProject lending = SampleProject.copy("lending-library", dir);

        BuildResult result = gradle(lending, "build").build();

        assertThat(outcome(result, ":acceptance-tests:test")).isEqualTo(TaskOutcome.SUCCESS);
        assertThat(lending.jarEntries("loans-testkit/build/libs/loans-testkit-1.0.0-SNAPSHOT.jar"))
                .contains("META-INF/jandex.idx", "META-INF/pickleflow/project.txt",
                        "com/example/loans/testkit/LoanSteps__PickleFlow.class",
                        "features/examples/borrowing.feature")
                .noneMatch(entry -> entry.startsWith("META-INF/services/io.pickleflow.")
                        || entry.startsWith("pickleflow/specification/")
                        || entry.equals("META-INF/pickleflow/generated.txt"));
        // @Branch is declared in the acceptance module's own main classes, which nothing publishes.
        assertThat(lending.reports("acceptance-tests/build/test-results/pickleflow"))
                .contains("A member borrows a book at the branch", "The branch catalog lists new loans")
                .contains("failures=\"0\"")
                .doesNotContain("A loan lasts three weeks");
    }

    @Test
    void aStepLibraryWhoseIndexCannotBeReadFailsTheBuild(@TempDir Path dir) throws IOException {
        SampleProject lending = SampleProject.copy("lending-library", dir);
        lending.writeGlueJarFromAnotherVersion("acceptance-tests/libs/loans-steps-0.9.jar");
        lending.append("acceptance-tests/build.gradle.kts", """

                dependencies {
                    testImplementation(files("libs/loans-steps-0.9.jar"))
                }
                """);

        BuildResult result = gradle(lending, ":acceptance-tests:test").buildAndFail();

        assertThat(outcome(result, ":acceptance-tests:indexTestPickleFlow")).isEqualTo(TaskOutcome.FAILED);
        assertThat(result.getOutput())
                .contains("loans-steps-0.9.jar")
                .contains("Its glue is missing from this build");
    }

    private static GradleRunner gradle(SampleProject project, String... arguments) {
        return GradleRunner.create()
                .withProjectDir(project.dir().toFile())
                .withArguments(arguments)
                .forwardOutput();
    }

    private static TaskOutcome outcome(BuildResult result, String path) {
        BuildTask task = result.task(path);
        assertThat(task).as("%s ran", path).isNotNull();
        return task.getOutcome();
    }
}
