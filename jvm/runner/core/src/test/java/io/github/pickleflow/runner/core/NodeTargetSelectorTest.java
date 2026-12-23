package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FeatureLocation;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.ObserverDefinition;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.runtime.Launcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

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
        assertThatThrownBy(() -> NodeTargetSelector.parse("features/a.feature:99999999999999"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NodeTargetSelector.Target("   ", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NodeTargetSelector.Target("features/a.feature", -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new NodeTargetSelector.Target("features/a.feature/", 0).format())
                .isEqualTo("features/a.feature");
        assertThat(new NodeTargetSelector.Target("./features/a.feature", 7).format())
                .isEqualTo("features/a.feature:7");
    }

    @Test
    void aFeatureFileMatchesTheTargetsItsNodesWould(@TempDir Path tempDir) throws Exception {
        Launcher.FeatureFile classpath = new Launcher.FeatureFile("features/shop/cart.feature",
                URI.create("classpath:features/shop/cart.feature"));
        Path onDisk = Files.createDirectories(tempDir.resolve("src/features")).resolve("checkout.feature");
        Files.writeString(onDisk, "Feature: Checkout\n");
        Launcher.FeatureFile directory = new Launcher.FeatureFile("checkout.feature", onDisk.toUri());

        assertThat(NodeTargetSelector.matchesAny(classpath, List.of(NodeTargetSelector.parse("features/shop"))))
                .isTrue();
        assertThat(NodeTargetSelector.matchesAny(classpath,
                List.of(NodeTargetSelector.parse("other.feature"), NodeTargetSelector.parse("shop/cart.feature:7"))))
                .as("a line target needs its whole file").isTrue();
        assertThat(NodeTargetSelector.matchesAny(classpath, List.of(NodeTargetSelector.parse("features/shopping"))))
                .isFalse();
        assertThat(NodeTargetSelector.matchesAny(classpath, List.of())).isFalse();
        assertThat(NodeTargetSelector.matchesAny(directory,
                List.of(NodeTargetSelector.parse(tempDir.resolve("src").toString())))).isTrue();
        assertThat(NodeTargetSelector.matchesAny(directory,
                List.of(NodeTargetSelector.parse(tempDir.resolve("elsewhere").toString())))).isFalse();
    }

    @Test
    void matchesFileUriDirectorySymlinkAndNodePredicate(@TempDir Path tempDir) throws Exception {
        Path featuresDir = Files.createDirectories(tempDir.resolve("features/nested"));
        Path featureFile = Files.writeString(featuresDir.resolve("real.feature"), "Feature: Real\n");
        Path otherFile = Files.writeString(tempDir.resolve("other.feature"), "Feature: Other\n");

        Leaf scenario = new Leaf(
                new Descriptor("real.feature:4", Descriptor.Kind.SCENARIO, "Real scenario", "scenario",
                        featureFile.toUri(), new Location(4, 3), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});

        assertThat(NodeTargetSelector.matchesPath(scenario, featureFile.toString())).isTrue();
        assertThat(NodeTargetSelector.matchesPath(scenario, featuresDir.toString())).isTrue();
        assertThat(NodeTargetSelector.matchesPath(scenario, otherFile.toString())).isFalse();
        assertThat(NodeTargetSelector.matchesPath(scenario, "   ")).isFalse();
        assertThat(NodeTargetSelector.matches(scenario, new NodeTargetSelector.Target("real.feature", 0))).isTrue();
        assertThat(NodeTargetSelector.matches(scenario, new NodeTargetSelector.Target("real.feature", 4))).isTrue();
        assertThat(NodeTargetSelector.matches(scenario, new NodeTargetSelector.Target("real.feature", 9))).isFalse();
        assertThat(NodeTargetSelector.matches(scenario, new NodeTargetSelector.Target("other.feature", 4))).isFalse();

        Node nonContainer = scenario;
        assertThat(NodeTargetSelector.featurePath(nonContainer)).isEqualTo("real.feature");
    }

    @Test
    void exactMatchWinsOverStepFallbackAndOverlappingTargetsDeduplicate() {
        Leaf step = new Leaf(
                new Descriptor("f.feature:5", Descriptor.Kind.STEP, "Given x", null, null,
                        new Location(5, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container scenario1 = new Container(
                new Descriptor("f.feature:4", Descriptor.Kind.SCENARIO, "S1", "scenario", null,
                        new Location(4, 3), List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step));
        Leaf exactSibling = new Leaf(
                new Descriptor("f.feature:5#2", Descriptor.Kind.SCENARIO, "S2", "scenario", null,
                        new Location(5, 3), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "F", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario1, exactSibling));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        assertThat(NodeTargetSelector.matchingIds(run, List.of(
                NodeTargetSelector.parse("f.feature:5"),
                NodeTargetSelector.parse("f.feature:5"))))
                .containsExactly("f.feature:5#2");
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

        out.reset();
        err.reset();
        int unmatchedQueryCode = PickleFlowMain.run(
                new String[] {"--spec", FailingSpec.class.getName(), "--select", "broken.feature:2", "--query", "@smoke"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(unmatchedQueryCode).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8))
                .contains("No PickleFlow scenarios matched selection (broken.feature:2) and query (@smoke)");

        out.reset();
        err.reset();
        int commaPathCode = PickleFlowMain.run(
                new String[] {"--spec", DummySpec.class.getName(), "--select", "features/a,b.feature:3"},
                NodeTargetSelectorTest.class.getClassLoader(),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(commaPathCode).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8))
                .contains("No PickleFlow scenarios matched selection: features/a,b.feature:3");
    }

    public static final class StubObjectContainerProvider implements ObjectContainerProvider {
        public StubObjectContainerProvider() {}

        @Override
        public ObjectContainer create(Configuration configuration, ClassLoader loader) {
            return new ObjectContainer() {
                @Override
                public void addClass(Class<?> glueClass) {}

                @Override
                public <T> void addInstance(Class<T> type, T instance) {}

                @Override
                public Lifetime open(String scope) {
                    return new StubLifetime();
                }
            };
        }
    }

    private static final class StubLifetime implements Lifetime {
        private final Map<Class<?>, Object> instances = new LinkedHashMap<>();

        @Override
        public <T> T getInstance(Class<T> type) {
            Object found = instances.get(type);
            if (found == null) {
                throw new NoSuchElementException(type.getName());
            }
            return type.cast(found);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Object found = instances.get(type);
            return found == null ? Optional.empty() : Optional.of(type.cast(found));
        }

        @Override
        public Lifetime open(String scope) {
            return new StubLifetime();
        }

        @Override
        public void close() {}
    }

    public static final class FailingSpec implements ExecutableSpecification {
        public FailingSpec() {}

        @Override
        public List<FeatureLocation> features() {
            URI uri = URI.create("classpath:broken.feature");
            return List.of(new FeatureLocation.Read("broken.feature", uri,
                    new GherkinParser().read("Feature: Broken\n  Scenario: Fail\n    Given missing step\n", uri)));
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
            return List.of(new AroundDefinition("Hooks.boom", "run", 0, GlueFilter.NONE, null, execution -> {
                throw new AssertionError("run hook boom");
            }, List.of()));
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
    void pickleFlowMainPrintsFailureDetailsToStderrWhenRunFails() throws Exception {
        Path servicesDir = Files.createTempDirectory("pf-main-services");
        try {
            Path providerFile = servicesDir.resolve(
                    "META-INF/services/io.github.pickleflow.runner.core.ObjectContainerProvider");
            Files.createDirectories(providerFile.getParent());
            Files.writeString(providerFile, StubObjectContainerProvider.class.getName() + "\n");
            ClassLoader loader = new URLClassLoader(
                    new URL[] {servicesDir.toUri().toURL()},
                    NodeTargetSelectorTest.class.getClassLoader());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int exitCode = PickleFlowMain.run(
                    new String[] {"--spec", FailingSpec.class.getName(),
                            "--set", "pickleflow.reporting.console.enabled=false",
                            "--set", "pickleflow.reporting.junit-xml.enabled=false"},
                    loader,
                    new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            assertThat(exitCode).isEqualTo(1);
            assertThat(err.toString(StandardCharsets.UTF_8))
                    .contains("PickleFlow execution failed:")
                    .contains("run hook boom");
        } finally {
            try (var walk = Files.walk(servicesDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // Best-effort cleanup.
                    }
                });
            }
        }
    }

    @Test
    void pickleFlowMainValidatesEqualsFlagsMissingValuesAndBadSpecClasses() {
        ClassLoader loader = NodeTargetSelectorTest.class.getClassLoader();
        for (String[] badArgs : List.of(
                new String[] {"--select"},
                new String[] {"--query"},
                new String[] {"--spec"},
                new String[] {"--parallelism"},
                new String[] {"--set"},
                new String[] {"--parallelism", "-1"},
                new String[] {"--parallelism", "abc"},
                new String[] {"--parallelism=-2"},
                new String[] {"--parallelism=xyz"},
                new String[] {"--set", "noequals"},
                new String[] {"--set", "=value"},
                new String[] {"--set=noequals"},
                new String[] {"--set==value"},
                new String[] {"--select", "a.feature:0"})) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int code = PickleFlowMain.run(badArgs, loader,
                    new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            assertThat(code).as("args=%s", List.of(badArgs)).isEqualTo(2);
        }

        for (String specClass : List.of(
                String.class.getName(),
                ExecutableSpecification.class.getName(),
                "no.such.SpecClass")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int code = PickleFlowMain.run(new String[] {"--spec=" + specClass, "--discover"}, loader,
                    new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            assertThat(code).as("spec=%s", specClass).isEqualTo(1);
            assertThat(err.toString(StandardCharsets.UTF_8)).contains("Error loading specifications:");
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int discoverCode = PickleFlowMain.run(
                new String[] {
                        "--spec=" + FailingSpec.class.getName(),
                        "--select=broken.feature:2",
                        "--query=is:scenario",
                        "--parallelism=2",
                        "--set=sample.k=v",
                        "--discover"
                },
                loader,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(discoverCode).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8))
                .contains("\"kind\":\"SCENARIO\"", "\"resourcePath\":\"broken.feature\"");
    }

    @Test
    void pickleFlowMainReturnsZeroForPassingRunWithEqualsFlags(@TempDir Path tempDir) throws Exception {
        Path providerFile = tempDir.resolve(
                "META-INF/services/io.github.pickleflow.runner.core.ObjectContainerProvider");
        Files.createDirectories(providerFile.getParent());
        Files.writeString(providerFile, StubObjectContainerProvider.class.getName() + "\n");
        ClassLoader loader = new URLClassLoader(
                new URL[] {tempDir.toUri().toURL()},
                NodeTargetSelectorTest.class.getClassLoader());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exitCode = PickleFlowMain.run(
                new String[] {
                        "--spec=" + DummySpec.class.getName(),
                        "--parallelism=1",
                        "--set=pickleflow.reporting.console.enabled=false"
                },
                loader,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(exitCode).isZero();
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty();
    }
}
