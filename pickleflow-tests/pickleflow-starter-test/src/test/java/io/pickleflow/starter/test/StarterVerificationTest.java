package io.pickleflow.starter.test;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Specification;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.SpecificationEvent;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.TestEngine;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class StarterVerificationTest {

    @Test
    void runsSpecThroughJUnitPlatformTestEngineByClassAndMethod() {
        LauncherDiscoveryRequest classRequest = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(CheckoutSpecTest.class))
                .build();
        SummaryGeneratingListener classSummaryListener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(classRequest, classSummaryListener);

        TestExecutionSummary classSummary = classSummaryListener.getSummary();
        assertThat(classSummary.getTotalFailureCount()).isZero();
        assertThat(classSummary.getTestsStartedCount()).isEqualTo(8);
        assertThat(classSummary.getTestsSucceededCount()).isEqualTo(8);
        assertThat(classSummary.getContainersStartedCount()).isGreaterThanOrEqualTo(5);

        LauncherDiscoveryRequest methodRequest = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectMethod(CheckoutSpecTest.class, "checkout"))
                .build();
        SummaryGeneratingListener methodSummaryListener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(methodRequest, methodSummaryListener);

        TestExecutionSummary methodSummary = methodSummaryListener.getSummary();
        assertThat(methodSummary.getTotalFailureCount()).isZero();
        assertThat(methodSummary.getTestsStartedCount()).isEqualTo(8);
        assertThat(methodSummary.getTestsSucceededCount()).isEqualTo(8);
        assertThat(ServiceLoader.load(TestEngine.class))
                .extracting(TestEngine::getId)
                .contains("pickleflow");

        TestPlan plan = LauncherFactory.create().discover(classRequest);
        List<TestIdentifier> nodes = new java.util.ArrayList<>();
        plan.getRoots().forEach(r -> {
            nodes.add(r);
            nodes.addAll(plan.getDescendants(r));
        });
        assertThat(nodes)
                .anyMatch(id -> id.getDisplayName().equals("Calculate bulk discount") && id.isContainer())
                .noneMatch(id -> id.getDisplayName().equals("Browser:chrome"));

        TestIdentifier expressCheckout = nodes.stream()
                .filter(id -> id.getDisplayName().equals("Express cart checkout") && id.isTest())
                .findFirst()
                .orElseThrow();
        SummaryGeneratingListener uniqueSummary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(
                LauncherDiscoveryRequestBuilder.request()
                        .selectors(DiscoverySelectors.selectUniqueId(expressCheckout.getUniqueId()))
                        .build(),
                uniqueSummary);
        assertThat(uniqueSummary.getSummary().getTestsStartedCount()).isEqualTo(1);
        assertThat(uniqueSummary.getSummary().getTestsSucceededCount()).isEqualTo(1);
    }

    @Test
    void runsSpecProgrammaticallyWithExplicitCollaborators() {
        RunRecorder recorder = new RunRecorder();
        RecordingEvents events = new RecordingEvents();
        List<String> lifecycle = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.class, 0, e -> lifecycle.add(e.getClass().getSimpleName()));

        try (ObjectFactory objects = ServiceLoader.load(ObjectFactory.class).findFirst().orElseThrow()) {
            objects.register(RunRecorder.class, recorder);
            for (GlueProvider provider : ServiceLoader.load(GlueProvider.class)) {
                provider.definition().registerEvents(events, objects);
            }

            Suite suite = Specification.builder("CheckoutStarterSuite")
                    .features("classpath:features/checkout.feature")
                    .config("classpath:checkout-test.properties")
                    .parallel()
                    .buildSuite();

            Status status = suite.run(rootContext(objects, events));
            assertThat(status).isEqualTo(Status.PASSED);
        }

        assertThat(recorder.workerStarts.get()).isBetween(1, 2);
        assertThat(recorder.maxConcurrentLocks.get()).isEqualTo(1);
        assertThat(recorder.reservedCount.get()).isEqualTo(2);
        assertThat(recorder.executedScenarios).hasSize(8);
        assertThat(lifecycle)
                .startsWith("SuiteStarted", "FeatureStarted")
                .endsWith("FeatureFinished", "SuiteFinished");
    }

    private static Context rootContext(ObjectFactory objects, EventPublisher events) {
        Configuration emptyConfig = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        ExpressionEngine emptyExpressions = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.empty();
            }
        };
        return new Context() {
            @Override
            public String name() {
                return "root";
            }

            @Override
            public Configuration configuration() {
                return emptyConfig;
            }

            @Override
            public ObjectFactory objects() {
                return objects;
            }

            @Override
            public ExpressionEngine expressions() {
                return emptyExpressions;
            }

            @Override
            public EventPublisher events() {
                return events;
            }
        };
    }

    private static final class RecordingEvents implements EventPublisher, EventSource {

        private record Subscription<T extends Event>(Class<T> type, int order, long seq, Consumer<T> listener) {
            void notifyIfMatches(Event event) {
                if (type.isInstance(event)) {
                    listener.accept(type.cast(event));
                }
            }
        }

        private final List<Subscription<?>> subscriptions = new CopyOnWriteArrayList<>();
        private long nextSeq;

        @Override
        public void publish(Event event) {
            subscriptions.stream()
                    .filter(s -> s.type().isInstance(event))
                    .sorted(Comparator.<Subscription<?>>comparingInt(Subscription::order)
                            .thenComparingLong(Subscription::seq))
                    .forEach(s -> s.notifyIfMatches(event));
        }

        @Override
        public synchronized <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
            subscriptions.add(new Subscription<>(type, order, nextSeq++, listener));
        }
    }
}
