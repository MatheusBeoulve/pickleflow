package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.AT;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.brokenFeature;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.container;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.failure;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.outcome;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.passed;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.step;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunRecordTest {

    private static final PlanNode STEP = step("cart.feature:4", "Given a cart", 4);
    private static final PlanNode SCENARIO = container(Kind.SCENARIO, "cart.feature:3", "Paying", 3, List.of(STEP));
    private static final PlanNode RULE = container(Kind.RULE, "cart.feature:2", "", 2, List.of(SCENARIO));
    private static final PlanNode FEATURE = container(Kind.FEATURE, "cart.feature", "Cart", 1, List.of(RULE));
    private static final PlanNode RUN = run(List.of(FEATURE));

    @Test
    void indexesEachNodesParentFeatureAndScenarioOnceThePlanIsToldOf() {
        RunRecord record = new RunRecord();
        assertThat(record.root()).isEmpty();
        assertThat(record.node("cart.feature:4")).isEmpty();

        record.on(new Plan("test", RUN, AT));
        record.on(new Plan("test", run(List.of()), AT));

        assertThat(record.root()).contains(RUN);
        assertThat(record.node("cart.feature:4")).contains(STEP);
        assertThat(record.node("elsewhere")).isEmpty();
        assertThat(record.parent("cart.feature:4")).contains(SCENARIO);
        assertThat(record.parent("run")).isEmpty();
        assertThat(record.feature("cart.feature:4")).contains(FEATURE);
        assertThat(record.feature("run")).isEmpty();
        assertThat(record.scenario("cart.feature:4")).contains(SCENARIO);
        assertThat(record.scenario("cart.feature:2")).isEmpty();
        assertThat(record.scenarios(RUN)).containsExactly(SCENARIO);
        assertThat(RULE.displayName()).isEqualTo("cart.feature:2");
    }

    @Test
    void refusesTwoNodesOfTheSameId() {
        RunRecord record = new RunRecord();
        Plan twice = new Plan("test", run(List.of(FEATURE, FEATURE)), AT);
        assertThatThrownBy(() -> record.on(twice)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cart.feature");
    }

    @Test
    void aContainerFailsOrIsPendingAsWhatItHoldsDoesElseAsItCompleted() {
        PlanNode pending = container(Kind.SCENARIO, "a.feature:3", "Pending", 3, List.of());
        PlanNode passing = container(Kind.SCENARIO, "a.feature:4", "Passing", 4, List.of());
        PlanNode failing = container(Kind.SCENARIO, "b.feature:3", "Failing", 3, List.of());
        PlanNode notRun = container(Kind.SCENARIO, "c.feature:3", "Not run", 3, List.of());
        PlanNode ruleOfItself = container(Kind.RULE, "c.feature:2", "Rule", 2, List.of(notRun));
        PlanNode a = container(Kind.FEATURE, "a.feature", "A", 1, List.of(pending, passing));
        PlanNode b = container(Kind.FEATURE, "b.feature", "B", 1, List.of(failing));
        PlanNode c = container(Kind.FEATURE, "c.feature", "C", 1, List.of(ruleOfItself));
        PlanNode broken = brokenFeature("d.feature", "d.feature");
        PlanNode root = run(List.of(a, b, c, broken));
        RunRecord record = new RunRecord();
        record.on(new Plan("test", root, AT));
        record.on(new NodeCompleted(pending.id(), 1, outcome(Status.PENDING, failure("todo"), 1), AT));
        record.on(new NodeCompleted(passing.id(), 2, passed(1), AT));
        record.on(new NodeCompleted(a.id(), 1, passed(2), AT));
        record.on(new NodeCompleted(failing.id(), 1, outcome(Status.FAILED, failure("boom"), 1), AT));
        record.on(new NodeCompleted(b.id(), 1, passed(2), AT));
        record.on(new NodeCompleted(ruleOfItself.id(), 1, outcome(Status.FAILED, failure("hook"), 1), AT));
        record.on(new NodeCompleted(broken.id(), 1, outcome(Status.FAILED, failure("parse"), 0), AT));

        assertThat(record.status(passing)).isEqualTo(Status.PASSED);
        assertThat(record.status(a)).isEqualTo(Status.PENDING);
        assertThat(record.status(b)).isEqualTo(Status.FAILED);
        assertThat(record.status(notRun)).isEqualTo(Status.SKIPPED);
        assertThat(record.status(c)).as("its rule failed").isEqualTo(Status.FAILED);
        assertThat(record.status(broken)).isEqualTo(Status.FAILED);
        assertThat(record.status(root)).as("never completed, but holds failures").isEqualTo(Status.FAILED);
        assertThat(record.completed(passing.id())).map(NodeCompleted::attempts).contains(2);
        assertThat(record.completed(root.id())).isEmpty();
    }
}
