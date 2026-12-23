package io.github.pickleflow.reporting.api;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunIndexTest {

    @Test
    void indexesParentsOwningFeaturesPathsAndDisplayNames() {
        Leaf step = new Leaf(
                new Descriptor("st1", Descriptor.Kind.STEP, "Given user pays", null, null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
        Container scenario = new Container(
                new Descriptor("sc1", Descriptor.Kind.SCENARIO, "Scenario", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step));
        Container rule = new Container(
                new Descriptor("r1", Descriptor.Kind.RULE, "Rule", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "Checkout", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(rule));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        RunIndex index = RunIndex.of(run);

        assertThat(index.parentOf(run)).isEmpty();
        assertThat(index.parentOf(step)).contains(scenario);
        assertThat(index.featureOf(run)).isEmpty();
        assertThat(index.featureOf(feature)).contains(feature);
        assertThat(index.featureOf(step)).contains(feature);
        assertThat(index.pathOf(step)).containsExactly(run, feature, rule, scenario, step);
        assertThat(RunIndex.displayName(step)).isEqualTo("Given user pays");

        Leaf blankStep = new Leaf(
                new Descriptor("blank-id", Descriptor.Kind.STEP, "  ", null, null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), l -> { });
        assertThat(RunIndex.displayName(blankStep)).isEqualTo("blank-id");
    }
}
