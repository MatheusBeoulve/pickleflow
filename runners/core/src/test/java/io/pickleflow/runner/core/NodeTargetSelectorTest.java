package io.pickleflow.runner.core;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.ObserverDefinition;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NodeTargetSelectorTest {

    @Test
    void parsesFileDirectoryLineAndWindowsPaths() {
        assertThat(NodeTargetSelector.parse("features/checkout.feature"))
                .isEqualTo(new NodeTargetSelector.Target("features/checkout.feature", 0));
        assertThat(NodeTargetSelector.parse("./features/checkout.feature:42"))
                .isEqualTo(new NodeTargetSelector.Target("features/checkout.feature", 42));
        assertThat(NodeTargetSelector.parse("features\\checkout.feature:7"))
                .isEqualTo(new NodeTargetSelector.Target("features/checkout.feature", 7));
        assertThat(NodeTargetSelector.parse("C:\\work\\features\\checkout.feature:15"))
                .isEqualTo(new NodeTargetSelector.Target("C:/work/features/checkout.feature", 15));
        assertThat(NodeTargetSelector.parse("C:\\work\\features\\checkout.feature"))
                .isEqualTo(new NodeTargetSelector.Target("C:/work/features/checkout.feature", 0));
        assertThat(NodeTargetSelector.parseList("features/a.feature:3, features/b.feature; "))
                .containsExactly(
                        new NodeTargetSelector.Target("features/a.feature", 3),
                        new NodeTargetSelector.Target("features/b.feature", 0));
    }

    @Test
    void rejectsInvalidTargets() {
        assertThatThrownBy(() -> NodeTargetSelector.parse("  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NodeTargetSelector.parse("features/a.feature:0"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void matchesFileDirectoryExactLineAndStepLine() {
        Leaf step = new Leaf(
                new Descriptor("features/shop/cart.feature:6", Descriptor.Kind.STEP, "Given an item", null, null,
                        new Location(6, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container scenario1 = new Container(
                new Descriptor("features/shop/cart.feature:4", Descriptor.Kind.SCENARIO, "Add item", "scenario", null,
                        new Location(4, 3), List.of(new Tag("smoke", Map.of(), 3, 3))),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step));
        Leaf row = new Leaf(
                new Descriptor("features/shop/cart.feature:15@1", Descriptor.Kind.SCENARIO, "Remove item", "scenario",
                        null, new Location(15, 7), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container examples = new Container(
                new Descriptor("features/shop/cart.feature:13", Descriptor.Kind.EXAMPLES, "", null, null,
                        new Location(13, 5), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(row));
        Container outline = new Container(
                new Descriptor("features/shop/cart.feature:10", Descriptor.Kind.OUTLINE, "Remove", null, null,
                        new Location(10, 3), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(examples));
        Container feature = new Container(
                new Descriptor("features/shop/cart.feature:1", Descriptor.Kind.FEATURE, "Cart", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario1, outline));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop"))))
                .containsExactly("features/shop/cart.feature:1");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop/cart.feature:4"))))
                .containsExactly("features/shop/cart.feature:4");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop/cart.feature:6"))))
                .containsExactly("features/shop/cart.feature:4");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop/cart.feature:10"))))
                .containsExactly("features/shop/cart.feature:10");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop/cart.feature:13"))))
                .containsExactly("features/shop/cart.feature:13");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/shop/cart.feature:15"))))
                .containsExactly("features/shop/cart.feature:15@1");
        assertThat(NodeTargetSelector.matchingIds(run, List.of(NodeTargetSelector.parse("features/other.feature"))))
                .isEmpty();
        assertThat(NodeTargetSelector.matchesPath(feature, "shop/cart.feature")).isTrue();
        assertThat(NodeTargetSelector.matchesPath(feature, "art.feature")).isFalse();
    }

    @Test
    void pickleFlowMainHandlesHelpInvalidArgsAndMissingSpecs() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        int helpCode = PickleFlowMain.run(new String[] {"--help"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(helpCode).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("--discover", "--select");

        out.reset();
        err.reset();
        int badCode = PickleFlowMain.run(new String[] {"--unknown"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(badCode).isEqualTo(2);

        out.reset();
        err.reset();
        int noSpecCode = PickleFlowMain.run(new String[] {"--discover"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(noSpecCode).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("No ExecutableSpecification found");
    }

    public static final class DummySpec implements ExecutableSpecification {
        public DummySpec() {}

        @Override
        public List<FeatureLocation> features() {
            return List.of();
        }

        @Override
        public List<StepDefinition> steps() {
            return List.of();
        }

        @Override
        public List<ParameterTypeDefinition> parameterTypes() {
            return List.of();
        }

        @Override
        public List<AroundDefinition> arounds() {
            return List.of();
        }

        @Override
        public List<ObserverDefinition> observers() {
            return List.of();
        }

        @Override
        public List<TagDefinition> tags() {
            return List.of();
        }
    }

    @Test
    void pickleFlowMainDiscoversJsonAndFailsOnUnmatchedSelect() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        int discoverCode = PickleFlowMain.run(
                new String[] {"--spec", DummySpec.class.getName(), "--discover"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(discoverCode).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("\"kind\":\"RUN\"", "\"children\":[]");

        out.reset();
        err.reset();
        int unmatchedCode = PickleFlowMain.run(
                new String[] {"--spec", DummySpec.class.getName(), "--select", "missing.feature:10"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(unmatchedCode).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("No PickleFlow scenarios matched selection");
    }
}
