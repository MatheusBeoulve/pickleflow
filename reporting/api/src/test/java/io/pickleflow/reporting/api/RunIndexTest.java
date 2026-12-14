package io.pickleflow.reporting.api;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Resolver;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunIndexTest {

    @Test
    void indexesParentsOwningFeaturesPathsAndResolvedNames() {
        Leaf step = new Leaf(
                new Descriptor("st1", Descriptor.Kind.STEP, "${stepName}", null, null, Location.UNKNOWN, List.of()),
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

        Resolver resolver = new Resolver() {
            @Override
            public String text(String raw) {
                return "${stepName}".equals(raw) ? "Given user pays" : raw;
            }

            @Override
            public Object value(String raw) {
                return text(raw);
            }
        };

        RunIndex index = RunIndex.of(run, resolver);

        assertThat(index.parentOf(run)).isEmpty();
        assertThat(index.parentOf(step)).contains(scenario);
        assertThat(index.featureOf(run)).isEmpty();
        assertThat(index.featureOf(feature)).contains(feature);
        assertThat(index.featureOf(step)).contains(feature);
        assertThat(index.pathOf(step)).containsExactly(run, feature, rule, scenario, step);
        assertThat(index.resolvedName(step)).isEqualTo("Given user pays");

        RunIndex rawIndex = RunIndex.of(run);
        assertThat(rawIndex.resolvedName(step)).isEqualTo("${stepName}");

        Leaf blankStep = new Leaf(
                new Descriptor("blank-id", Descriptor.Kind.STEP, "  ", null, null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), l -> { });
        RunIndex throwingIndex = RunIndex.of(blankStep, new Resolver() {
            @Override
            public String text(String raw) {
                throw new IllegalStateException("broken");
            }

            @Override
            public Object value(String raw) {
                return raw;
            }
        });
        assertThat(throwingIndex.resolvedName(blankStep)).isEqualTo("blank-id");
        RunIndex brokenResolverIndex = RunIndex.of(step, new Resolver() {
            @Override
            public String text(String raw) {
                throw new IllegalStateException("broken");
            }

            @Override
            public Object value(String raw) {
                return raw;
            }
        });
        assertThat(brokenResolverIndex.resolvedName(step)).isEqualTo("${stepName}");
    }
}
