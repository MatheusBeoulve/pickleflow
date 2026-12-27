package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.events.Value;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.container;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.failure;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static org.assertj.core.api.Assertions.assertThat;

class ServiceMessagesTest {

    @Test
    void escapesWhatTeamCityGivesMeaning() {
        assertThat(ServiceMessages.escape("a|b'c\nd\re[f]g")).isEqualTo("a||b|'c|nd|re|[f|]g");
        assertThat(ServiceMessages.escape("\u0085\u2028\u2029")).isEqualTo("|x|l|p");
    }

    @Test
    void locatesANodeByItsFeaturePathAndLine() {
        assertThat(ServiceMessages.locationHint(run(List.of()))).isEmpty();
        assertThat(ServiceMessages.locationHint(container(Kind.FEATURE, "features/no-line.feature", "", 0, List.of())))
                .isEqualTo("pickleflow://features/no-line.feature");
        assertThat(ServiceMessages.locationHint(container(Kind.SCENARIO, "features/a.feature:4", "", 4, List.of())))
                .isEqualTo("pickleflow://features/a.feature:4");
    }

    @Test
    void tellsOfAFailureByItsMessageAndTrace() {
        assertThat(ServiceMessages.messageOf(failure("boom"))).isEqualTo("boom");
        assertThat(ServiceMessages.messageOf(null)).isEqualTo("Failed");
        assertThat(ServiceMessages.stackTraceOf(failure("boom"))).isEqualTo("AssertionError: boom");
        assertThat(ServiceMessages.stackTraceOf(null)).isEmpty();
    }

    @Test
    void teamCityTestsEmitsPublishedLogsAndBalancesLifecycleMessages() {
        PlanNode scenario = container(Kind.SCENARIO, "features/a.feature:4", "Paying", 4, List.of());
        PlanNode feature = container(Kind.FEATURE, "features/a.feature:1", "Cart", 1, List.of(scenario));
        PlanNode root = run(List.of(feature));
        Instant at = Instant.parse("2026-12-27T12:00:00Z");

        StringBuilder out = new StringBuilder();
        try (TeamCityTests listener = new TeamCityTests(out)) {
            listener.on(new Plan("pickleflow", root, at));
            listener.on(new NodeStarted(feature.id(), at));
            listener.on(new NodeStarted(scenario.id(), at));
            listener.on(new Published(scenario.id(), Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("hello")), at));
            listener.on(new Published(scenario.id(), Published.ATTACHMENT, Map.of("name", new Value.Text("shot")),
                    new Content("image/png", new Content.Base64("YWJjZA==")), at));
            listener.on(new NodeCompleted(scenario.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(5), null), at));
            listener.on(new NodeCompleted(feature.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(8), null), at));
            listener.on(new NodeCompleted(root.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(10), null), at));
        }

        String text = out.toString();
        assertThat(text).contains("testStdOut").contains("hello").contains("attachment shot (image/png, 4 bytes)");
        assertThat(count(text, "testSuiteStarted")).isEqualTo(count(text, "testSuiteFinished"));
        assertThat(count(text, "testStarted")).isEqualTo(count(text, "testFinished"));
    }

    private static int count(String text, String token) {
        return text.split("##teamcity\\[" + token + " ", -1).length - 1;
    }
}
