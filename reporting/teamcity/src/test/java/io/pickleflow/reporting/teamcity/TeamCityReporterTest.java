package io.pickleflow.reporting.teamcity;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TeamCityReporterTest {

    @Test
    void disabledByDefaultAndEscapesSpecialCharacters() {
        Configuration empty = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        TeamCityReporter reporter = new TeamCityReporter();
        assertThat(reporter.id()).isEqualTo("teamcity");
        assertThat(reporter.enabled(empty)).isFalse();
        assertThat(TeamCitySession.escape("a|b'c\nd\re[f]g")).isEqualTo("a||b|'c|nd|re|[f|]g");
    }

    @Test
    void emitsHierarchyPassFailPendingSkippedAndLocationHints() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCitySession session = new TeamCitySession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf pass = scenario("features/cart.feature:4", "Pass [1]", 4);
        Leaf fail = scenario("features/cart.feature:8", "Fail 'x'", 8);
        Leaf pending = scenario("features/cart.feature:12", "Pending", 12);
        Leaf skipped = scenario("features/cart.feature:16", "Skipped", 16);
        Container feature = new Container(
                new Descriptor("features/cart.feature:1", Descriptor.Kind.FEATURE, "Cart", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(pass, fail, pending, skipped));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        session.on(new Started(run, 1, now));
        session.on(new Started(feature, 1, now));

        session.on(new Started(pass, 1, now));
        session.on(new Completed(pass, 1, new Result(Status.PASSED, null, Duration.ofMillis(12)), now));

        session.on(new Started(fail, 1, now));
        session.on(new Completed(fail, 1, new Result(Status.FAILED, new AssertionError("boom|bad"), Duration.ofMillis(5)), now));

        session.on(new Started(pending, 1, now));
        session.on(new Completed(pending, 1, new Result(Status.PENDING, new PendingException("wip"), Duration.ofMillis(1)), now));

        session.on(new Completed(skipped, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));

        session.on(new Completed(feature, 1, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(20)), now));
        session.on(new Completed(run, 1, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(25)), now));

        String output = buffer.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("\n##teamcity[testSuiteStarted nodeId='features/cart.feature:1' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://features/cart.feature:1']\n")
                .contains("##teamcity[testStarted nodeId='features/cart.feature:4' parentNodeId='features/cart.feature:1' "
                        + "name='Pass |[1|]' captureStandardOutput='false' locationHint='pickleflow://features/cart.feature:4']")
                .contains("##teamcity[testFinished nodeId='features/cart.feature:4' parentNodeId='features/cart.feature:1' "
                        + "name='Pass |[1|]' duration='12']")
                .contains("##teamcity[testFailed nodeId='features/cart.feature:8' parentNodeId='features/cart.feature:1' "
                        + "name='Fail |'x|'' message='boom||bad'")
                .contains("##teamcity[testIgnored nodeId='features/cart.feature:12' parentNodeId='features/cart.feature:1' "
                        + "name='Pending' message='wip']")
                .contains("##teamcity[testIgnored nodeId='features/cart.feature:16' parentNodeId='features/cart.feature:1' "
                        + "name='Skipped' message='Skipped' locationHint='pickleflow://features/cart.feature:16']")
                .contains("##teamcity[testSuiteFinished nodeId='features/cart.feature:1' parentNodeId='0' name='Cart' "
                        + "duration='20']");
    }

    private static Leaf scenario(String id, String name, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), List.of()), List.of(), List.of(), List.of(), lifetime -> {});
    }
}
