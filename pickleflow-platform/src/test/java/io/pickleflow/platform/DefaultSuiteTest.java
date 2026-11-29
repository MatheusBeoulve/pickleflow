package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.InjectionException;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.Node;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.Specification;
import io.pickleflow.processor.api.SpecificationEvent;
import io.pickleflow.processor.api.UndefinedStepException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultSuiteTest {

    @Test
    void executesPoolSuiteWithWorkerScopedDependencies() {
        SuiteFactory factory = new DefaultSuiteFactory();
        AtomicInteger workers = new AtomicInteger();
        List<String> seen = new CopyOnWriteArrayList<>();

        Suite pool = factory.pool("workers", 2)
                .aroundWorker(0, (ctx, next) -> {
                    int id = workers.incrementAndGet();
                    ctx.objects().register(String.class, "slot-" + id);
                    next.proceed(ctx);
                });
        for (int i = 1; i <= 5; i++) {
            int task = i;
            pool = pool.add("task-" + i, ctx -> seen.add(task + ":" + ctx.objects().get(String.class).orElseThrow()));
        }

        try (var objects = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            Status status = pool.run(PickleFlowRunner.defaultContext(
                    "root", PropertiesConfiguration.of(Map.of()), objects, new DefaultEventBus()));
            assertThat(status).isEqualTo(Status.PASSED);
            assertThat(workers.get()).isEqualTo(2);
            assertThat(seen).hasSize(5);
        }
    }

    @Test
    void buildsAndRunsSpecificationStreamWithGlueDefinitionStepMatcherAndWhereFiltering() {
        assertThat(Specification.builder("FromSpi")).isInstanceOf(DefaultSpecificationBuilder.class);

        List<Feature> parsed = DefaultGherkin.standard().parse("""
                Feature: Storefront
                  @smoke
                  Scenario: Kept
                    Given a cart worth 25
                  @wip
                  Scenario: Skipped
                    Given a cart worth 99
                """, null);

        List<String> ran = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .parameterType(ParameterType.of("cents", "\\d+", "int"))
                .around(Around.Scope.SCENARIO, 0, Queries.parse("@smoke"), (ctx, target, next) -> {
                    ran.add("mw:" + target.scenario().name());
                    next.proceed(ctx);
                })
                .step(StepType.of("cart#worth", StepType.Kind.GIVEN, "a cart worth {cents}"),
                        (ctx, call) -> ran.add(
                                call.scenario().name() + ":" + call.capture(0) + ":"
                                        + ctx.configuration().get("env", String.class).orElse("none")))
                .build();

        DefaultEventBus events = new DefaultEventBus();
        List<String> lifecycle = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.class, 0, e -> lifecycle.add(e.getClass().getSimpleName()));

        Stream<Node> spec = new DefaultSpecificationBuilder("StorefrontSuite")
                .features(parsed)
                .config(PropertiesConfiguration.of(Map.of("env", "staging")))
                .where("@smoke AND NOT @wip")
                .parallel()
                .glue(glue)
                .build();

        Status status = PickleFlowRunner.run(
                spec,
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                events,
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("mw:Kept", "Kept:25:staging");
        assertThat(lifecycle).containsExactly(
                "SuiteStarted",
                "FeatureStarted",
                "ScenarioStarted",
                "StepStarted",
                "StepFinished",
                "ScenarioFinished",
                "FeatureFinished",
                "SuiteFinished");
    }

    @Test
    void indexesLiteralAndParameterizedStepsWithCacheAndWhereDisambiguation() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                Feature: Indexed Dispatch
                  Background:
                    Given an empty session

                  @fast
                  Scenario: Fast checkout
                    When a customer adds "apple"
                    Then the checkout completes

                  @slow
                  Scenario: Slow checkout
                    When a customer adds "banana"
                    Then the checkout completes
                """, null);

        List<String> log = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .step(StepType.of("session#empty", StepType.Kind.GIVEN, "an empty session"),
                        (ctx, call) -> log.add("bg:" + call.scenario().name()))
                .step(StepType.of("cart#add", StepType.Kind.WHEN, "a customer adds {string}"),
                        (ctx, call) -> log.add("add:" + call.unquotedCapture(0)))
                .step(StepType.of("checkout#fast", StepType.Kind.THEN, "the checkout completes"),
                        Queries.parse("@fast"),
                        (ctx, call) -> log.add("done:fast"))
                .step(StepType.of("checkout#slow", StepType.Kind.THEN, "the checkout completes"),
                        Queries.parse("@slow"),
                        (ctx, call) -> log.add("done:slow"))
                .build();

        Stream<Node> spec = new DefaultSpecificationBuilder("IndexedSuite")
                .features(parsed)
                .serial()
                .glue(glue)
                .build();

        Status status = PickleFlowRunner.run(
                spec,
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                new DefaultEventBus(),
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(log).containsExactly(
                "bg:Fast checkout",
                "add:apple",
                "done:fast",
                "bg:Slow checkout",
                "add:banana",
                "done:slow");
    }

    @Test
    void detectsAmbiguousMatchBetweenLiteralAndParameterizedSteps() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                Feature: Ambiguity
                  Scenario: Overlapping literal and expression
                    When the service starts
                """, null);

        GlueProvider ambiguous = TestGlue.builder()
                .step(StepType.of("svc#literal", StepType.Kind.WHEN, "the service starts"),
                        (ctx, call) -> {})
                .step(StepType.of("svc#param", StepType.Kind.WHEN, "the service {word}"),
                        (ctx, call) -> {})
                .build();

        DefaultEventBus events = new DefaultEventBus();
        List<SpecificationEvent.StepFinished> stepFailures = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.StepFinished.class, 0, event -> {
            if (event.failure() != null) {
                stepFailures.add(event);
            }
        });

        Stream<Node> spec = new DefaultSpecificationBuilder("AmbiguousSuite")
                .features(parsed)
                .glue(ambiguous)
                .build();

        Status status = PickleFlowRunner.run(
                spec,
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                events,
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.FAILED);
        assertThat(stepFailures).singleElement().satisfies(event -> {
            assertThat(event.status()).isEqualTo(Status.FAILED);
            assertThat(event.failure())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Ambiguous step definitions matched");
        });
    }

    public static final class OuterScopeGlue {
        private final AtomicInteger counter = new AtomicInteger();

        int nextCount() {
            return counter.incrementAndGet();
        }
    }

    public static final class ScenarioScopeGlue {
        private final List<String> seen = new CopyOnWriteArrayList<>();

        void record(String step) {
            seen.add(step);
        }

        List<String> seen() {
            return seen;
        }
    }

    @Test
    void resolvesInstanceMiddlewaresAcrossOuterAndIsolatedScenarioScopes() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                Feature: Scoped Instances
                  Scenario: One
                    Given a step
                    Then verify isolated scenario glue

                  Scenario: Two
                    Given a step
                    Then verify isolated scenario glue
                """, null);

        List<String> outerIds = new CopyOnWriteArrayList<>();
        List<Integer> scenarioCounts = new CopyOnWriteArrayList<>();

        GlueProvider glue = TestGlue.builder()
                .glue(OuterScopeGlue.class, ScenarioScopeGlue.class)
                .around(Around.Scope.SUITE, 0, (ctx, target, next) -> {
                    outerIds.add("suite:" + resolve(ctx.objects(), OuterScopeGlue.class).nextCount());
                    next.proceed(ctx);
                })
                .around(Around.Scope.FEATURE, 0, (ctx, target, next) -> {
                    outerIds.add("feature:" + resolve(ctx.objects(), OuterScopeGlue.class).nextCount());
                    next.proceed(ctx);
                })
                .around(Around.Scope.WORKER, 0, (ctx, target, next) -> {
                    outerIds.add("worker:" + resolve(ctx.objects(), OuterScopeGlue.class).nextCount());
                    next.proceed(ctx);
                })
                .around(Around.Scope.SCENARIO, 0, (ctx, target, next) -> {
                    resolve(ctx.objects(), ScenarioScopeGlue.class).record("mw");
                    next.proceed(ctx);
                })
                .step(StepType.of("scope#step", StepType.Kind.GIVEN, "a step"),
                        (ctx, call) -> resolve(ctx.objects(), ScenarioScopeGlue.class).record("step"))
                .step(StepType.of("scope#verify", StepType.Kind.THEN, "verify isolated scenario glue"),
                        (ctx, call) -> scenarioCounts.add(
                                resolve(ctx.objects(), ScenarioScopeGlue.class).seen().size()))
                .build();

        Stream<Node> spec = new DefaultSpecificationBuilder("ScopedInstancesSuite")
                .features(parsed)
                .serial()
                .glue(glue)
                .build();

        Status status = PickleFlowRunner.run(
                spec,
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                new DefaultEventBus(),
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(outerIds).containsExactly("suite:1", "feature:2");
        assertThat(scenarioCounts).containsExactly(2, 2);
    }

    @Test
    void layersMultiSourceConfigAppliesPlatformOverridesAndInterpolatesValues(@TempDir Path tempDir) throws Exception {
        Path baseProps = tempDir.resolve("base.properties");
        Files.writeString(baseProps, "tier=gold\nfallback.only=from-file\npickleflow.strategy=parallel\n");

        List<Feature> raw = DefaultGherkin.standard().parse("""
                Feature: Config & Interpolation
                  @gold
                  Scenario: Kept gold
                    Given env "${tier}" fallback "${fallback.only:def}" expr "#{dynamicExpr}"

                  @silver
                  Scenario: Filtered silver
                    Given env "silver" fallback "x" expr "y"
                """, tempDir.resolve("config.feature").toUri());

        List<String> seen = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .step(StepType.of("cfg#step", StepType.Kind.GIVEN, "env {string} fallback {string} expr {string}"),
                        (ctx, call) -> seen.add(call.unquotedCapture(0) + "|"
                                + call.unquotedCapture(1) + "|"
                                + call.unquotedCapture(2) + "|"
                                + ctx.configuration().get("pickleflow.concurrency", Integer.class).orElse(1)))
                .build();

        DefaultSuite suite = PlatformConfigurationContext.withOverride(
                PropertiesConfiguration.of(Map.of("pickleflow.concurrency", "3")),
                () -> new DefaultSpecificationBuilder("LayeredConfig")
                        .features(raw)
                        .config(baseProps.toUri().toString())
                        .config(PropertiesConfiguration.of(Map.of("pickleflow.where", "@gold")))
                        .glue(glue)
                        .buildSuite());

        DefaultSuite featureSuite = (DefaultSuite) suite.entries().get(0).invocation();
        assertThat(featureSuite.maxConcurrency()).isEqualTo(3);
        assertThat(featureSuite.entries()).singleElement()
                .extracting(DefaultSuite.Entry::name)
                .isEqualTo("Kept gold");

        DefaultEventBus events = new DefaultEventBus();
        ExpressionEngine exprEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expr, ExpressionContext context, Class<T> clazz) {
                return "dynamicExpr".equals(expr) ? Optional.of(clazz.cast("evaluated-42")) : Optional.empty();
            }
        };
        try (var rootObjects = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            Context rootCtx = new DefaultContext(
                    "root", PropertiesConfiguration.of(Map.of()), rootObjects, exprEngine, events);
            assertThat(suite.run(rootCtx)).isEqualTo(Status.PASSED);
        }
        assertThat(seen).containsExactly("gold|from-file|evaluated-42|3");
    }

    @Test
    void disambiguatesStepArgumentsEmitsSnippetsStatusesAndRemainingSkippedEvents() {
        List<Feature> argAndUndefined = DefaultGherkin.standard().parse("""
                Feature: Step Dispatch & Diagnostics
                  Scenario: Argument overload works cleanly
                    Given payload is captured
                    Given payload is captured
                      | key | val |
                      | k1  | v1  |
                    Given payload is captured
                      \"\"\"
                      hello doc
                      \"\"\"

                  Scenario: Undefined step emits Java snippet and skips remaining
                    Given missing step with "alice" and 7
                    Then unreachable step after failure
                """, null);
        List<Feature> pendingFeature = DefaultGherkin.standard().parse("""
                Feature: Pending Feature
                  Scenario: Pending step yields pending status
                    Given work in progress
                """, null);
        List<Feature> abortedFeature = DefaultGherkin.standard().parse("""
                Feature: Aborted Feature
                  Scenario: Aborted assumption yields skipped status
                    Given precondition fails
                """, null);

        List<String> calls = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .step(StepType.of("arg#none", StepType.Kind.GIVEN, "payload is captured"),
                        (ctx, call) -> calls.add("none"))
                .step(StepType.of("arg#table", StepType.Kind.GIVEN, "payload is captured",
                                List.of(), StepType.Argument.DATA_TABLE, ""),
                        (ctx, call) -> calls.add("table:" + call.dataTable().asMap().get("k1")))
                .step(StepType.of("arg#doc", StepType.Kind.GIVEN, "payload is captured",
                                List.of(), StepType.Argument.DOC_STRING, ""),
                        (ctx, call) -> calls.add("doc:" + call.docString().content().trim()))
                .step(StepType.of("unreachable#step", StepType.Kind.THEN, "unreachable step after failure"),
                        (ctx, call) -> calls.add("unreachable"))
                .step(StepType.of("pending#step", StepType.Kind.GIVEN, "work in progress"),
                        (ctx, call) -> {
                            throw new PendingException("not done yet");
                        })
                .step(StepType.of("abort#step", StepType.Kind.GIVEN, "precondition fails"),
                        (ctx, call) -> Assumptions.assumeTrue(false, "env unavailable"))
                .build();

        DefaultEventBus events = new DefaultEventBus();
        List<SpecificationEvent.StepFinished> stepEvents = new CopyOnWriteArrayList<>();
        List<SpecificationEvent.ScenarioFinished> scenarioEvents = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.StepFinished.class, 0, stepEvents::add);
        events.subscribe(SpecificationEvent.ScenarioFinished.class, 0, scenarioEvents::add);

        Status pendingStatus = PickleFlowRunner.run(
                new DefaultSpecificationBuilder("PendingSuite").features(pendingFeature).serial().glue(glue).build(),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                events,
                DefaultSuiteTest.class.getClassLoader());
        assertThat(pendingStatus).isEqualTo(Status.PENDING);

        Status abortedStatus = PickleFlowRunner.run(
                new DefaultSpecificationBuilder("AbortedSuite").features(abortedFeature).serial().glue(glue).build(),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                events,
                DefaultSuiteTest.class.getClassLoader());
        assertThat(abortedStatus).isEqualTo(Status.SKIPPED);

        Status status = PickleFlowRunner.run(
                new DefaultSpecificationBuilder("DiagnosticsSuite").features(argAndUndefined).serial().glue(glue).build(),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                events,
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.FAILED);
        assertThat(calls).containsExactly("none", "table:v1", "doc:hello doc");

        assertThat(scenarioEvents).extracting(e -> e.scenario().name() + ":" + e.status())
                .containsExactly(
                        "Pending step yields pending status:PENDING",
                        "Aborted assumption yields skipped status:SKIPPED",
                        "Argument overload works cleanly:PASSED",
                        "Undefined step emits Java snippet and skips remaining:FAILED");

        assertThat(stepEvents)
                .filteredOn(e -> e.scenario().name().equals("Undefined step emits Java snippet and skips remaining"))
                .extracting(SpecificationEvent.StepFinished::status)
                .containsExactly(Status.FAILED, Status.SKIPPED);

        Throwable undefinedErr = stepEvents.stream()
                .filter(e -> e.failure() instanceof UndefinedStepException)
                .findFirst()
                .orElseThrow()
                .failure();
        assertThat(undefinedErr).isInstanceOf(UndefinedStepException.class);
        assertThat(((UndefinedStepException) undefinedErr).suggestedSnippet())
                .contains("@Given(\"missing step with {string} and {int}\")")
                .contains("PendingException");
    }

    @Test
    void preservesLogicalRuleAndOutlineTreeAboveGroupScheduler() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                # extended: true
                @featTag
                Feature: Logical Hierarchy
                  @ruleTag
                  Rule: Pricing Rules
                    @Browser("firefox")
                    Scenario Outline: Tier discount
                      When tier <tier> spends <amount>
                      Examples:
                        | tier | amount |
                        | GOLD | 100    |
                        | VIP  | 200    |
                """, null).stream().map(f -> DefaultGherkin.standard().expand(f)).toList();

        List<String> log = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .groupTag(java.lang.annotation.Annotation.class, "Browser", "", Group.Strategy.POOL, 2)
                .around(Around.Scope.WORKER, 0, (ctx, target, next) -> {
                    log.add("worker:" + target.groupTag().value().orElse(""));
                    next.proceed(ctx);
                })
                .step(StepType.of("tier#spend", StepType.Kind.WHEN, "tier {word} spends {int}"),
                        (ctx, call) -> log.add("step:" + call.capture(0) + ":" + call.capture(1)))
                .build();

        DefaultSuite root = new DefaultSpecificationBuilder("HierarchySuite")
                .features(parsed)
                .serial()
                .glue(glue)
                .buildSuite();

        DefaultSuite featureSuite = (DefaultSuite) root.entries().get(0).invocation();
        assertThat(featureSuite.metadata().kind()).isEqualTo(NodeMetadata.Kind.FEATURE);
        assertThat(featureSuite.metadata().tags()).containsExactly("featTag");
        assertThat(featureSuite.executionGroups()).hasSize(1);

        DefaultSuite ruleSuite = (DefaultSuite) featureSuite.entries().get(0).invocation();
        assertThat(ruleSuite.metadata().kind()).isEqualTo(NodeMetadata.Kind.RULE);
        assertThat(ruleSuite.name()).isEqualTo("Pricing Rules");
        assertThat(ruleSuite.metadata().tags()).containsExactly("ruleTag");

        DefaultSuite outlineSuite = (DefaultSuite) ruleSuite.entries().get(0).invocation();
        assertThat(outlineSuite.metadata().kind()).isEqualTo(NodeMetadata.Kind.OUTLINE);
        assertThat(outlineSuite.entries()).hasSize(2);
        assertThat(((DefaultSuite) outlineSuite.entries().get(0).invocation()).metadata().kind())
                .isEqualTo(NodeMetadata.Kind.SCENARIO);

        Status status = PickleFlowRunner.run(
                Stream.of(root),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                new DefaultEventBus(),
                DefaultSuiteTest.class.getClassLoader());
        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(log).contains("worker:firefox", "step:GOLD:100", "step:VIP:200");
    }

    @Test
    void bucketsByGroupAliasFiltersGroupMiddlewareWithWhereAndUnquotesBackslashesCleanly() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                # extended: true
                Feature: Group Aliases & Escapes
                  @ci
                  @Navegador("chrome")
                  Scenario: Runs CI browser
                    Given quoted text "a\\\\'b" and "\\\\\\""

                  @local
                  @Navegador("edge")
                  Scenario: Runs non-CI browser
                    Given quoted text "plain" and "ok"
                """, null);

        List<String> log = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .groupTag(java.lang.annotation.Annotation.class, "Browser", List.of("Navegador"), "", Group.Strategy.SERIAL, 1)
                .around(Around.Scope.GROUP, 0, Queries.parse("@ci"), (ctx, target, next) -> {
                    log.add("ci-group:" + target.groupTag().value().orElse(""));
                    next.proceed(ctx);
                })
                .step(StepType.of("esc#quoted", StepType.Kind.GIVEN, "quoted text {string} and {string}"),
                        (ctx, call) -> log.add(call.unquotedCapture(0) + "|" + call.unquotedCapture(1)))
                .build();

        Status status = PickleFlowRunner.run(
                new DefaultSpecificationBuilder("AliasAndEscapeSuite").features(parsed).serial().glue(glue).build(),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                new DefaultEventBus(),
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(log).containsExactly(
                "ci-group:chrome",
                "a\\'b|\\\"",
                "plain|ok");
    }

    static final class CartState {
        int items;
    }

    static final class OrderGlue {
        final CartState cart;

        OrderGlue(CartState cart) {
            this.cart = cart;
        }
    }

    static final class CircularA {
        CircularA(CircularB b) {}
    }

    static final class CircularB {
        CircularB(CircularA a) {}
    }

    @Test
    void instantiatesGlueWithZeroReflectionFactoryAndDetectsCycles() {
        List<Feature> parsed = DefaultGherkin.standard().parse("""
                Feature: Factory Glue
                  Scenario: Uses constructor injected glue without no-arg constructor
                    Given cart has 3 items
                """, null);

        List<Integer> observed = new CopyOnWriteArrayList<>();
        GlueProvider glue = TestGlue.builder()
                .glue(OrderGlue.class, objects -> new OrderGlue(resolve(objects, CartState.class)))
                .step(StepType.of("factory#step", StepType.Kind.GIVEN, "cart has 3 items"), (ctx, call) -> {
                    OrderGlue orderGlue = resolve(ctx.objects(), OrderGlue.class);
                    orderGlue.cart.items += 3;
                    observed.add(orderGlue.cart.items);
                })
                .build();

        Status status = PickleFlowRunner.run(
                new DefaultSpecificationBuilder("FactorySuite").features(parsed).serial().glue(glue).build(),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()),
                new DefaultEventBus(),
                DefaultSuiteTest.class.getClassLoader());

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(observed).containsExactly(3);

        try (ObjectFactory root = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            root.registerFactory(CircularA.class, objects -> new CircularA(resolve(objects, CircularB.class)));
            root.registerFactory(CircularB.class, objects -> new CircularB(resolve(objects, CircularA.class)));
            assertThatThrownBy(() -> root.get(CircularA.class))
                    .isInstanceOf(InjectionException.class)
                    .hasMessageContaining("Circular dependency");
        }
    }

    @Test
    void failingScenarioDoesNotStopLaterScenariosOrFeatures() {
        List<Feature> features = DefaultGherkin.standard().parse("""
                Feature: A
                  Scenario: first
                    When it fails
                    And it passes
                  Scenario: second
                    When it passes
                Feature: B
                  @Pool
                  Scenario: pooled fails
                    When it fails
                  @Pool
                  Scenario: pooled passes
                    When it passes
                """, null);
        GlueProvider glue = TestGlue.builder()
                .groupTag(Group.class, "Pool", "PoolBucket", Group.Strategy.POOL, 2)
                .step(StepType.of("x#fail", StepType.Kind.WHEN, "it fails"), (ctx, call) -> {
                    throw new AssertionError("boom");
                })
                .step(StepType.of("x#pass", StepType.Kind.ANY, "it passes"), (ctx, call) -> {})
                .build();
        DefaultEventBus events = new DefaultEventBus();
        List<String> scenarios = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.ScenarioFinished.class, 0,
                e -> scenarios.add(e.scenario().name() + ":" + e.status()));

        Status status = PickleFlowRunner.run(glue, features, PropertiesConfiguration.of(Map.of()),
                ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader()), events);

        assertThat(status).isEqualTo(Status.FAILED);
        assertThat(scenarios).containsExactlyInAnyOrder(
                "first:FAILED", "second:PASSED", "pooled fails:FAILED", "pooled passes:PASSED");
    }

    @Test
    void skipsTheActionsAfterAFailureButStillRunTheirMiddlewares() throws Exception {
        List<String> ran = new CopyOnWriteArrayList<>();
        Suite suite = new DefaultSuiteFactory().serial("steps")
                .around(0, (ctx, next) -> {
                    try {
                        next.proceed(ctx);
                    } catch (IllegalStateException failure) {
                        ran.add("around saw:" + failure.getMessage());
                        throw failure;
                    }
                })
                .aroundEach(0, (ctx, next) -> {
                    ran.add("each:" + ctx.name());
                    next.proceed(ctx);
                })
                .add("a", ctx -> ran.add("a"))
                .add("b", ctx -> {
                    ran.add("b");
                    throw new IllegalStateException("b failed");
                })
                .add("c", ctx -> ran.add("c"));

        try (ObjectFactory objects = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            Context context = PickleFlowRunner.defaultContext(
                    "root", PropertiesConfiguration.of(Map.of()), objects, new DefaultEventBus());

            assertThat(suite.run(context)).isEqualTo(Status.FAILED);
            assertThat(ran).containsExactly("each:a", "a", "each:b", "b", "each:c", "around saw:b failed");

            ran.clear();
            assertThatThrownBy(() -> suite.proceed(context)).hasMessage("b failed");
            assertThat(ran).containsExactly("each:a", "a", "each:b", "b", "each:c", "around saw:b failed");
        }
    }

    @Test
    void runIsolatesChildNodesWhileProceedStopsAtFirstFailure() throws Exception {
        List<String> ran = new CopyOnWriteArrayList<>();
        Suite suite = new DefaultSuiteFactory().serial("children")
                .add(new DefaultSuiteFactory().serial("a").add("a", ctx -> {
                    ran.add("a");
                    throw new IllegalStateException("a failed");
                }))
                .add(new DefaultSuiteFactory().serial("b").add("b", ctx -> ran.add("b")));

        try (ObjectFactory objects = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            Context context = PickleFlowRunner.defaultContext(
                    "root", PropertiesConfiguration.of(Map.of()), objects, new DefaultEventBus());

            assertThat(suite.run(context)).isEqualTo(Status.FAILED);
            assertThat(ran).containsExactly("a", "b");

            ran.clear();
            assertThatThrownBy(() -> suite.proceed(context)).hasMessage("a failed");
            assertThat(ran).containsExactly("a");
        }
    }

    @Test
    void publishesEachNodeOnceWhenAMiddlewareRetries() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Node flaky = new DefaultSuiteFactory().serial("flaky")
                .around(0, (ctx, next) -> {
                    try {
                        next.proceed(ctx);
                    } catch (AssertionError firstAttempt) {
                        next.proceed(ctx);
                    }
                })
                .add("step", ctx -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new AssertionError("first attempt");
                    }
                });
        DefaultSuite root = (DefaultSuite) new DefaultSuiteFactory().serial("root").add(flaky);
        DefaultEventBus events = new DefaultEventBus();
        List<String> published = new CopyOnWriteArrayList<>();
        events.subscribe(NodeEvent.class, 0, e -> published.add(
                e.getClass().getSimpleName() + ":" + e.node().name()));

        try (ObjectFactory objects = ObjectFactories.createRoot(DefaultSuiteTest.class.getClassLoader())) {
            Status status = root.run(PickleFlowRunner.defaultContext(
                    "root", PropertiesConfiguration.of(Map.of()), objects, events), node -> true);

            assertThat(status).isEqualTo(Status.PASSED);
            assertThat(published).containsExactly(
                    "Started:root", "Started:flaky", "Finished:flaky", "Finished:root");
        }
    }

    @Test
    void mapsFailuresToStatusByType() {
        assertThat(DefaultSuite.statusOf(null)).isEqualTo(Status.PASSED);
        assertThat(DefaultSuite.statusOf(new PendingException())).isEqualTo(Status.PENDING);
        assertThat(DefaultSuite.statusOf(new TestAbortedException("assumption"))).isEqualTo(Status.SKIPPED);
        assertThat(DefaultSuite.statusOf(new AssertionError("boom"))).isEqualTo(Status.FAILED);
    }

    /** The instance of {@code type} in {@code objects}, registering the class when absent (as generated glue does). */
    private static <T> T resolve(ObjectFactory objects, Class<T> type) {
        if (objects.get(type).isEmpty()) {
            objects.register(type);
        }
        return objects.get(type).orElseThrow();
    }
}
