package io.pickleflow.junit.jupiter;

import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.DefaultSpecificationBuilder;
import io.pickleflow.platform.DefaultSuite;
import io.pickleflow.platform.DefaultSuiteFactory;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.Node;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.ScopeTarget;
import io.pickleflow.processor.api.Specification;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PickleFlowTestEngineTest {

    @TempDir
    static Path sharedTempDir;

    static class SampleSpec {

        private static final List<String> LOG = new CopyOnWriteArrayList<>();

        @ExecutableSpecification
        Stream<Node> composedSuites() {
            SuiteFactory factory = new DefaultSuiteFactory();
            Suite guarded = factory.serial("Guarded scenario")
                    .around(0, (ctx, next) -> {
                        // skip without invoking next
                    })
                    .add("Never executed", ctx -> LOG.add("unexpected"));

            Suite normal = factory.serial("Passing scenario")
                    .add("Record step", ctx -> LOG.add("scenario-step:" + ctx.name()));

            Suite feature = factory.parallel("Feature container")
                    .add(normal)
                    .add(guarded);

            return Stream.of(feature);
        }

        @ExecutableSpecification
        static Stream<Node> directNodes() {
            return Stream.of(
                    new DefaultSuiteFactory().serial("first-leaf")
                            .add("first-leaf", ctx -> LOG.add("leaf-1:" + ctx.name())),
                    new DefaultSuiteFactory().serial("second-leaf")
                            .add("second-leaf", ctx -> LOG.add("leaf-2:" + ctx.name())));
        }
    }

    static class InvalidSpec {

        @ExecutableSpecification
        String invalidReturnType() {
            return "not a stream";
        }
    }

    static class RichGherkinSpec {

        static final List<String> EVENTS = new CopyOnWriteArrayList<>();
        static volatile Path featureFile;

        @ExecutableSpecification
        Stream<Node> featureSuite() {
            GlueDefinition definition = GlueDefinition.builder()
                    .groupTag(Group.class, "Pool", "PoolBucket", Group.Strategy.POOL, 2)
                    .step(StepType.of("rich#pass", StepType.Kind.GIVEN, "step {word} runs with {string}"),
                            (ctx, call) -> EVENTS.add("run:" + call.capture(0) + ":" + call.unquotedCapture(1)))
                    .step(StepType.of("rich#abort", StepType.Kind.GIVEN, "step aborts"),
                            (ctx, call) -> Assumptions.assumeTrue(false, "aborted by assumption"))
                    .build();
            GlueProvider glue = glue(definition, Around.Scope.WORKER, null, (ctx, next) -> {
                EVENTS.add("worker:" + ctx.name());
                next.proceed(ctx);
            });

            return new DefaultSpecificationBuilder("RichJUnitSuite")
                    .features(featureFile.toUri().toString())
                    .glue(glue)
                    .build();
        }
    }

    static class FailureIsolationSpec {

        static final List<String> RAN = new CopyOnWriteArrayList<>();
        static final AtomicInteger FLAKY = new AtomicInteger();

        @ExecutableSpecification
        Stream<Node> features() {
            List<Feature> features = DefaultGherkin.standard().parse("""
                    Feature: Isolation
                      Scenario: fails
                        When it fails
                      @Retry
                      Scenario: flaky then passes
                        When it is flaky
                      @Pool
                      Scenario: pooled fails
                        When it fails
                      @Pool
                      Scenario: pooled passes
                        When it passes
                    Feature: Later
                      Scenario: still runs
                        When it passes
                    """, null);
            GlueDefinition definition = GlueDefinition.builder()
                    .groupTag(Group.class, "Pool", "PoolBucket", Group.Strategy.POOL, 2)
                    .step(StepType.of("iso#fail", StepType.Kind.WHEN, "it fails"), (ctx, call) -> {
                        RAN.add("fail");
                        throw new AssertionError("boom");
                    })
                    .step(StepType.of("iso#flaky", StepType.Kind.WHEN, "it is flaky"), (ctx, call) -> {
                        RAN.add("flaky");
                        if (FLAKY.incrementAndGet() == 1) {
                            throw new AssertionError("first attempt");
                        }
                    })
                    .step(StepType.of("iso#pass", StepType.Kind.WHEN, "it passes"), (ctx, call) -> RAN.add("pass"))
                    .build();
            GlueProvider glue = glue(definition, Around.Scope.SCENARIO, Queries.parse("@Retry"), (ctx, next) -> {
                try {
                    next.proceed(ctx);
                } catch (AssertionError firstAttempt) {
                    next.proceed(ctx);
                }
            });
            return new DefaultSpecificationBuilder("IsolationSuite").features(features).glue(glue).build();
        }
    }

    @Test
    void failingScenariosDoNotStopSiblingsAndRetriedScenariosReportOnce() {
        FailureIsolationSpec.RAN.clear();
        FailureIsolationSpec.FLAKY.set(0);
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(FailureIsolationSpec.class))
                .build();
        SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, summaryListener);

        TestExecutionSummary summary = summaryListener.getSummary();
        assertThat(summary.getTestsStartedCount()).isEqualTo(5);
        assertThat(summary.getTestsFailedCount()).isEqualTo(2);
        assertThat(summary.getTestsSucceededCount()).isEqualTo(3);
        assertThat(summary.getContainersFailedCount()).isZero();
        assertThat(FailureIsolationSpec.RAN)
                .containsExactlyInAnyOrder("fail", "flaky", "flaky", "fail", "pass", "pass");
    }

    @Test
    void exposesStableEngineId() {
        assertThat(new PickleFlowTestEngine().getId()).isEqualTo(PickleFlowTestEngine.ENGINE_ID);
    }

    @Test
    void discoversAndExecutesClassAndMethodFactoriesReturningNodes() {
        SampleSpec.LOG.clear();
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(SampleSpec.class))
                .build();
        SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, summaryListener);

        TestExecutionSummary summary = summaryListener.getSummary();
        assertThat(summary.getTotalFailureCount()).isZero();
        assertThat(summary.getTestsStartedCount()).isEqualTo(3);
        assertThat(summary.getTestsSucceededCount()).isEqualTo(3);
        assertThat(summary.getTestsSkippedCount()).isEqualTo(1);
        assertThat(SampleSpec.LOG).containsExactlyInAnyOrder(
                "scenario-step:Record step",
                "leaf-1:first-leaf",
                "leaf-2:second-leaf");

        SampleSpec.LOG.clear();
        LauncherDiscoveryRequest methodRequest = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectMethod(SampleSpec.class, "directNodes"))
                .build();
        SummaryGeneratingListener methodSummaryListener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(methodRequest, methodSummaryListener);

        TestExecutionSummary methodSummary = methodSummaryListener.getSummary();
        assertThat(methodSummary.getTestsStartedCount()).isEqualTo(2);
        assertThat(methodSummary.getTestsSucceededCount()).isEqualTo(2);
        assertThat(methodSummary.getTestsSkippedCount()).isZero();
        assertThat(SampleSpec.LOG).containsExactly("leaf-1:first-leaf", "leaf-2:second-leaf");
    }

    @Test
    void rejectsNonStreamExecutableSpecificationMethods() {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(InvalidSpec.class))
                .build();
        assertThatThrownBy(() -> LauncherFactory.create().discover(request))
                .hasCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage(
                        "@ExecutableSpecification method " + InvalidSpec.class.getName()
                                + "#invalidReturnType must take no parameters and return Stream<? extends Node>");
    }

    @Test
    void exposesFileSourceTagsLogicalHierarchyJUnitConfigUniqueIdRerunAndAbortedStatus() throws Exception {
        Path featureFile = sharedTempDir.resolve("rich.feature");
        Files.writeString(featureFile, """
                # extended: true
                Feature: Rich JUnit Feature
                  Rule: Business Rule
                    @smoke @Pool("db")
                    Scenario: Empty scenario is test

                    @smoke @Pool("db")
                    Scenario Outline: Param outline
                      Given step <name> runs with "${env.label:defaultVal}"
                      Examples:
                        | name  |
                        | alpha |
                        | beta  |

                    @wip
                    Scenario: Aborted scenario
                      Given step aborts
                """);
        RichGherkinSpec.featureFile = featureFile;
        RichGherkinSpec.EVENTS.clear();

        Launcher launcher = LauncherFactory.create();
        LauncherDiscoveryRequest fullReq = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(RichGherkinSpec.class))
                .configurationParameter("env.label", "from-junit")
                .build();

        TestPlan plan = launcher.discover(fullReq);
        List<TestIdentifier> allIds = collectAll(plan);

        TestIdentifier ruleId = allIds.stream()
                .filter(id -> id.getDisplayName().equals("Business Rule"))
                .findFirst().orElseThrow();
        assertThat(ruleId.isContainer()).isTrue();
        assertThat(ruleId.getSource()).containsInstanceOf(FileSource.class);
        assertThat(((FileSource) ruleId.getSource().orElseThrow()).getPosition())
                .isPresent()
                .get()
                .extracting(p -> p.getLine())
                .isEqualTo(3);

        TestIdentifier emptyScenarioId = allIds.stream()
                .filter(id -> id.getDisplayName().equals("Empty scenario is test"))
                .findFirst().orElseThrow();
        assertThat(emptyScenarioId.isTest()).isTrue();
        assertThat(emptyScenarioId.getTags()).extracting(org.junit.platform.engine.TestTag::getName)
                .contains("smoke");

        assertThat(allIds).noneMatch(id -> id.getDisplayName().contains("PoolBucket"));

        Map<String, TestExecutionResult.Status> statuses = new ConcurrentHashMap<>();
        SummaryGeneratingListener summary = new SummaryGeneratingListener();
        launcher.execute(fullReq, summary, new TestExecutionListener() {
            @Override
            public void executionFinished(TestIdentifier id, TestExecutionResult result) {
                if (id.isTest()) {
                    statuses.put(id.getDisplayName(), result.getStatus());
                }
            }
        });
        assertThat(summary.getSummary().getTestsSucceededCount()).isEqualTo(3);
        assertThat(summary.getSummary().getTestsAbortedCount()).isEqualTo(1);
        assertThat(summary.getSummary().getTotalFailureCount()).isZero();
        assertThat(statuses.get("Aborted scenario")).isEqualTo(TestExecutionResult.Status.ABORTED);
        assertThat(RichGherkinSpec.EVENTS).contains("worker:PoolBucket#1", "run:alpha:from-junit", "run:beta:from-junit");

        // Verify TagFilter + UniqueIdSelector single-scenario rerun preserving group/worker middlewares
        RichGherkinSpec.EVENTS.clear();
        TestIdentifier outlineRow = allIds.stream()
                .filter(id -> id.getDisplayName().contains("[#1]"))
                .findFirst().orElseThrow();

        LauncherDiscoveryRequest rerunReq = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectUniqueId(outlineRow.getUniqueId()))
                .configurationParameter("env.label", "rerun-cfg")
                .build();
        SummaryGeneratingListener rerunSummary = new SummaryGeneratingListener();
        launcher.execute(rerunReq, rerunSummary);
        assertThat(rerunSummary.getSummary().getTestsStartedCount()).isEqualTo(1);
        assertThat(rerunSummary.getSummary().getTestsSucceededCount()).isEqualTo(1);
        assertThat(RichGherkinSpec.EVENTS).containsExactly("worker:PoolBucket#1", "run:alpha:rerun-cfg");

        // Verify pickleflow.where and JUnit TagFilter
        RichGherkinSpec.EVENTS.clear();
        LauncherDiscoveryRequest tagReq = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(RichGherkinSpec.class))
                .filters(TagFilter.includeTags("smoke"))
                .configurationParameter("pickleflow.where", "@Pool")
                .build();
        SummaryGeneratingListener tagSummary = new SummaryGeneratingListener();
        launcher.execute(tagReq, tagSummary);
        assertThat(tagSummary.getSummary().getTestsStartedCount()).isEqualTo(3);
        assertThat(tagSummary.getSummary().getTestsAbortedCount()).isZero();
    }

    private static List<TestIdentifier> collectAll(TestPlan plan) {
        List<TestIdentifier> collected = new java.util.ArrayList<>();
        for (TestIdentifier root : plan.getRoots()) {
            collectRec(plan, root, collected);
        }
        return collected;
    }

    private static void collectRec(TestPlan plan, TestIdentifier current, List<TestIdentifier> out) {
        out.add(current);
        for (TestIdentifier child : plan.getChildren(current)) {
            collectRec(plan, child, out);
        }
    }

    /** Glue with {@code definition}'s data and one around method on the nodes of {@code scope} that {@code where} selects. */
    private static GlueProvider glue(
            GlueDefinition definition, Around.Scope scope, @Nullable QueryExpression where, Middleware around) {
        return new GlueProvider() {
            @Override
            public GlueDefinition definition() {
                return definition;
            }

            @Override
            public Suite wire(Around.Scope nodeScope, Suite suite, ScopeTarget target) {
                if (nodeScope != scope || (where != null && !target.matches(where))) {
                    return suite;
                }
                return nodeScope == Around.Scope.WORKER ? suite.aroundWorker(0, around) : suite.around(0, around);
            }

            @Override
            public void subscribe(EventSource events, ObjectFactory objects) {
            }
        };
    }
}
