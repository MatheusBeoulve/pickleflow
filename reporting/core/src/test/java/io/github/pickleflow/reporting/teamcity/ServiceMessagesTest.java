package io.github.pickleflow.reporting.teamcity;

import io.github.pickleflow.interchange.events.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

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
}
