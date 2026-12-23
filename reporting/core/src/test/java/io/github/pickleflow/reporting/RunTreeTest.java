package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.PlanNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.container;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.step;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunTreeTest {

    private static final PlanNode STEP = step("cart.feature:4", "Given a cart", 4);
    private static final PlanNode SCENARIO = container(Kind.SCENARIO, "cart.feature:3", "Paying", 3, List.of(STEP));
    private static final PlanNode RULE = container(Kind.RULE, "cart.feature:2", "", 2, List.of(SCENARIO));
    private static final PlanNode FEATURE = container(Kind.FEATURE, "cart.feature", "Cart", 1, List.of(RULE));
    private static final PlanNode RUN = run(List.of(FEATURE));

    @Test
    void indexesEachNodesParentPathFeatureAndScenario() {
        RunTree tree = RunTree.of(RUN);

        assertThat(tree.root()).isEqualTo(RUN);
        assertThat(tree.node("cart.feature:4")).contains(STEP);
        assertThat(tree.node("elsewhere")).isEmpty();
        assertThat(tree.parent("cart.feature:4")).contains(SCENARIO);
        assertThat(tree.parent("run")).isEmpty();
        assertThat(tree.path("cart.feature:4")).containsExactly(RUN, FEATURE, RULE, SCENARIO, STEP);
        assertThat(tree.path("elsewhere")).isEmpty();
        assertThat(tree.feature("cart.feature:4")).contains(FEATURE);
        assertThat(tree.feature("run")).isEmpty();
        assertThat(tree.scenario("cart.feature:4")).contains(SCENARIO);
        assertThat(tree.scenario("cart.feature:2")).isEmpty();
        assertThat(RULE.displayName()).isEqualTo("cart.feature:2");
    }

    @Test
    void refusesTwoNodesOfTheSameId() {
        PlanNode twice = run(List.of(FEATURE, FEATURE));
        assertThatThrownBy(() -> RunTree.of(twice)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cart.feature");
    }
}
