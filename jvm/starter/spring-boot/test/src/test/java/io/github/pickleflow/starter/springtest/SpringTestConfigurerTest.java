package io.github.pickleflow.starter.springtest;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.spring.FeatureScoped;
import io.github.pickleflow.injection.spring.ScenarioScoped;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.tree.Configuring;
import io.github.pickleflow.runner.RunnerConfigurations;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import io.github.pickleflow.starter.springtest.found.FoundSpecs;
import jakarta.annotation.PreDestroy;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@NullMarked
class SpringTestConfigurerTest {

    // ---------------------------------------------------------------------------------------------
    // Test Spring configurations
    // ---------------------------------------------------------------------------------------------

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class AlphaConfig {
        @Bean
        IdentityBean identityBean() {
            return new IdentityBean("alpha");
        }

        @Bean
        GreetingBean greetingBean(@Value("${greeting.text:hello-alpha}") String text) {
            return new GreetingBean(text);
        }

        @Bean
        @ScenarioScoped
        ScenarioTracker scenarioTracker() {
            return new ScenarioTracker();
        }

        @Bean
        @FeatureScoped
        FeatureTracker featureTracker() {
            return new FeatureTracker();
        }

        @Bean
        @Scope(value = SpringObjectContainer.SCENARIO_SCOPE, proxyMode = ScopedProxyMode.TARGET_CLASS)
        ProxiedDraft proxiedDraft() {
            return new ProxiedDraft();
        }
    }

    static final class DraftReadingGlue {
        @Autowired
        ProxiedDraft draft;
    }

    /** A scenario's bean glue holds a proxy of. */
    public static class ProxiedDraft {
        private static final AtomicInteger SEQ = new AtomicInteger();
        private final int id = SEQ.incrementAndGet();

        public int id() {
            return id;
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class BetaConfig {
        @Bean
        IdentityBean identityBean() {
            return new IdentityBean("beta");
        }

        @Bean
        GreetingBean greetingBean(@Value("${greeting.text:hello-beta}") String text) {
            return new GreetingBean(text);
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class DuplicateBeansConfig {
        @Bean
        GreetingBean first() {
            return new GreetingBean("first");
        }

        @Bean
        GreetingBean second() {
            return new GreetingBean("second");
        }
    }

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=alpha-prop")
    static class AlphaTestSpec {}

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=alpha-prop")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
    static class AlphaOtherDirtyBeforeSpec {}

    @SpringBootTest(classes = BetaConfig.class, properties = "greeting.text=beta-prop")
    @ActiveProfiles("beta")
    static class BetaTestSpec {}

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=dirty-after-prop")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    static class DirtyAfterTestSpec {}

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=dirty-before-prop")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
    static class DirtyBeforeTestSpec {}

    @SpringBootTest(classes = DuplicateBeansConfig.class)
    static class DuplicateBeansTestSpec {}

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=parallel-prop")
    static class ParallelTestSpec {}

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=failed-configure-prop")
    static class FailedConfigureTestSpec {}

    static final class IdentityBean {
        private static final AtomicInteger SEQ = new AtomicInteger();
        final int id = SEQ.incrementAndGet();
        final String label;

        IdentityBean(String label) {
            this.label = label;
        }
    }

    record GreetingBean(String text) {}

    @ScenarioScoped
    static final class ScenarioTracker implements DisposableBean {
        static final AtomicInteger CREATED = new AtomicInteger();
        static final AtomicInteger DESTROYED = new AtomicInteger();
        final int id = CREATED.incrementAndGet();

        @Override
        public void destroy() {
            DESTROYED.incrementAndGet();
        }
    }

    @FeatureScoped
    static final class FeatureTracker implements AutoCloseable {
        static final AtomicInteger CREATED = new AtomicInteger();
        static final AtomicInteger CLOSED = new AtomicInteger();
        final int id = CREATED.incrementAndGet();

        @Override
        public void close() {
            CLOSED.incrementAndGet();
        }
    }

    @Service
    static final class MissingSpringService {}

    static final class PlainGlueSteps implements AutoCloseable {
        final GreetingBean greeting;
        final ScenarioTracker tracker;
        final Configuration configuration;
        static final AtomicInteger CLOSED = new AtomicInteger();

        PlainGlueSteps(GreetingBean greeting, ScenarioTracker tracker, Configuration configuration) {
            this.greeting = greeting;
            this.tracker = tracker;
            this.configuration = configuration;
        }

        @Override
        public void close() {
            CLOSED.incrementAndGet();
        }
    }

    static final class DisposableGlueSteps implements DisposableBean {
        static final AtomicInteger DESTROYED = new AtomicInteger();
        final GreetingBean greeting;

        @Autowired
        DisposableGlueSteps(GreetingBean greeting) {
            this.greeting = greeting;
        }

        @Override
        public void destroy() {
            DESTROYED.incrementAndGet();
        }
    }

    static final class AmbiguousCtorGlue {
        AmbiguousCtorGlue(GreetingBean a) {}

        AmbiguousCtorGlue(IdentityBean b) {}
    }

    static final class MissingDepGlue {
        MissingDepGlue(Runnable missing) {}
    }

    static final class CircularA {
        CircularA(CircularB b) {}
    }

    static final class CircularB {
        CircularB(CircularA a) {}
    }

    static final class ThrowingGlue {
        ThrowingGlue(GreetingBean greeting) {
            throw new IllegalArgumentException("ctor boom: " + greeting.text());
        }
    }

    static final class PeerGlue {
        static final AtomicInteger DESTROYED = new AtomicInteger();
        final int id = DESTROYED.get() * 1000 + System.identityHashCode(this);

        @PreDestroy
        void preDestroy() {
            DESTROYED.incrementAndGet();
        }
    }

    static final class FieldInjectedGlue implements BeanFactoryAware, ApplicationContextAware, InitializingBean {
        @Autowired
        GreetingBean greeting;
        @Autowired
        PeerGlue peer;
        @Autowired
        Configuration configuration;
        @Value("${greeting.text}")
        String text;
        @Nullable BeanFactory beanFactory;
        @Nullable ApplicationContext applicationContext;
        boolean initialized;

        @Override
        public void setBeanFactory(BeanFactory beanFactory) {
            this.beanFactory = beanFactory;
        }

        @Override
        public void setApplicationContext(ApplicationContext applicationContext) {
            this.applicationContext = applicationContext;
        }

        @Nullable PeerGlue peerFromBeanFactory;

        @Override
        public void afterPropertiesSet() {
            initialized = true;
            peerFromBeanFactory = Objects.requireNonNull(beanFactory).getBean(PeerGlue.class);
        }
    }

    /** Records what Spring's test listeners see, for the test listener lifecycle. */
    public static final class RecordingListener implements TestExecutionListener {
        static final List<String> EVENTS = new CopyOnWriteArrayList<>();

        @Override
        public void beforeTestClass(TestContext testContext) {
            EVENTS.add("beforeTestClass");
        }

        @Override
        public void prepareTestInstance(TestContext testContext) {
            EVENTS.add("prepareTestInstance");
        }

        @Override
        public void beforeTestMethod(TestContext testContext) {
            ListenedTestSpec instance = (ListenedTestSpec) testContext.getTestInstance();
            EVENTS.add("beforeTestMethod " + instance.greeting.text());
        }

        @Override
        public void beforeTestExecution(TestContext testContext) {
            EVENTS.add("beforeTestExecution");
        }

        @Override
        public void afterTestExecution(TestContext testContext) {
            EVENTS.add("afterTestExecution " + exception(testContext));
        }

        @Override
        public void afterTestMethod(TestContext testContext) {
            EVENTS.add("afterTestMethod " + exception(testContext));
        }

        @Override
        public void afterTestClass(TestContext testContext) {
            EVENTS.add("afterTestClass");
        }

        private static String exception(TestContext testContext) {
            Throwable thrown = testContext.getTestException();
            return thrown == null ? "passed" : thrown.getMessage();
        }
    }

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=listened")
    @TestExecutionListeners(listeners = RecordingListener.class,
            mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
    static class ListenedTestSpec {
        @Autowired
        GreetingBean greeting;
    }

    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=listened")
    @TestExecutionListeners(listeners = RecordingListener.class,
            mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
    interface ListenedAnnotationsOnly {}

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private static Lifetime newRootLifetime() {
        return new StubLifetime(null, Map.of(
                Configuration.class, RunnerConfigurations.ofMap(Map.of("app.runner", "pickleflow"))));
    }

    private static final class StubLifetime implements Lifetime {
        private final @Nullable StubLifetime parent;
        private final Map<Class<?>, Object> objects = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private boolean closed;

        StubLifetime(@Nullable StubLifetime parent, Map<Class<?>, Object> initial) {
            this.parent = parent;
            this.objects.putAll(initial);
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            return findInstance(type).orElseThrow(() -> new NoSuchElementException(type.getName()));
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            Object direct = objects.get(type);
            if (direct != null) {
                return Optional.of(type.cast(direct));
            }
            return parent != null ? parent.findInstance(type) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            objects.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {
            closeables.add(resource);
        }

        @Override
        public Lifetime open(String scope) {
            return new StubLifetime(this, Map.of());
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            Collections.reverse(closeables);
            for (AutoCloseable c : closeables) {
                try {
                    c.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    private static Container scenarioNode(String id, Configurer configurer, Action action) {
        Leaf step = new Leaf(
                new Descriptor(id + ":2", Descriptor.Kind.STEP, "step", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(), action);
        return new Container(
                new Descriptor(id + ":1", Descriptor.Kind.SCENARIO, id, "scenario", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(Configuring.middleware(configurer)), List.of(), List.of(step));
    }

    // ---------------------------------------------------------------------------------------------
    // Tests
    // ---------------------------------------------------------------------------------------------

    @Test
    void supportsMixedSpringSlicesAndCachesMatchingContextsInOneRun() {
        AtomicInteger alpha1 = new AtomicInteger();
        AtomicInteger alpha2 = new AtomicInteger();
        AtomicInteger beta1 = new AtomicInteger();

        Container s1 = scenarioNode("alpha1", SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
            assertThat(lt.getInstance(GreetingBean.class).text()).isEqualTo("alpha-prop");
            assertThat(lt.getInstance(IdentityBean.class).label).isEqualTo("alpha");
            alpha1.set(lt.getInstance(IdentityBean.class).id);
        });
        Container s2 = scenarioNode("alpha2", SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
            assertThat(lt.getInstance(GreetingBean.class).text()).isEqualTo("alpha-prop");
            alpha2.set(lt.getInstance(IdentityBean.class).id);
        });
        Container s3 = scenarioNode("beta1", SpringTestConfigurer.of(BetaTestSpec.class), lt -> {
            assertThat(lt.getInstance(GreetingBean.class).text()).isEqualTo("beta-prop");
            assertThat(lt.getInstance(IdentityBean.class).label).isEqualTo("beta");
            ApplicationContext ctx = lt.getInstance(ApplicationContext.class);
            assertThat(ctx.getEnvironment().getActiveProfiles()).containsExactly("beta");
            beta1.set(lt.getInstance(IdentityBean.class).id);
        });

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(s1, s2, s3));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(2, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        assertThat(alpha1.get()).isEqualTo(alpha2.get());
        assertThat(beta1.get()).isNotEqualTo(alpha1.get());
    }

    @Test
    void dirtiesContextAfterClassAndBeforeClassWithoutDoubleBootOnFirstInvocation() {
        AtomicInteger after1 = new AtomicInteger();
        AtomicInteger after2 = new AtomicInteger();
        Container a1 = scenarioNode("after1", SpringTestConfigurer.of(DirtyAfterTestSpec.class),
                lt -> after1.set(lt.getInstance(IdentityBean.class).id));
        Container a2 = scenarioNode("after2", SpringTestConfigurer.of(DirtyAfterTestSpec.class),
                lt -> after2.set(lt.getInstance(IdentityBean.class).id));

        AtomicInteger before1 = new AtomicInteger();
        AtomicInteger before2 = new AtomicInteger();
        Container b1 = scenarioNode("before1", SpringTestConfigurer.of(DirtyBeforeTestSpec.class),
                lt -> before1.set(lt.getInstance(IdentityBean.class).id));
        Container b2 = scenarioNode("before2", SpringTestConfigurer.of(DirtyBeforeTestSpec.class),
                lt -> before2.set(lt.getInstance(IdentityBean.class).id));

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(a1, a2, b1, b2));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }
        assertThat(after2.get()).isNotEqualTo(after1.get());
        assertThat(before2.get()).isNotEqualTo(before1.get());
        // First BEFORE_CLASS invocation must not wastefully boot+close+reboot
        assertThat(before1.get() - after2.get()).isEqualTo(1);
    }

    @Test
    void scopesOfATestClassStartTogetherWhenSpringBootFindsItsConfiguration() {
        List<Node> scenarios = new ArrayList<>();
        for (Class<?> spec : FoundSpecs.ALL) {
            for (int i = 0; i < 6; i++) {
                scenarios.add(scenarioNode(spec.getSimpleName() + "-" + i, SpringTestConfigurer.of(spec),
                        lt -> assertThat(lt.getInstance(ApplicationContext.class)).isNotNull()));
            }
        }
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                scenarios.size(), OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), scenarios);
        List<Throwable> failures = new CopyOnWriteArrayList<>();

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(scenarios.size(), Clock.systemUTC()).run(run, root, e -> {
                Throwable failure = e instanceof Finished finished ? finished.result().failure() : null;
                if (failure != null) {
                    failures.add(failure);
                }
            });
            assertThat(failures).isEmpty();
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }
    }

    @Test
    void coordinatesParallelReadersWithConcurrentDirtyingSafely() {
        Set<Integer> seenIds = ConcurrentHashMap.newKeySet();
        List<Node> scenarios = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            boolean dirty = (i % 4 == 0);
            SpringTestConfigurer cfg = SpringTestConfigurer.of(ParallelTestSpec.class, dirty, dirty);
            scenarios.add(scenarioNode("par-" + i, cfg, lt -> {
                GreetingBean bean = lt.getInstance(GreetingBean.class);
                assertThat(bean.text()).isEqualTo("parallel-prop");
                seenIds.add(lt.getInstance(IdentityBean.class).id);
            }));
        }
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                4, OnChildFailure.STOP, List.of(), List.of(), List.of(), scenarios);

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(4, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }
        assertThat(seenIds.size()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void failsFastOnNestedDirtyBeforeInsteadOfDeadlockingAndAllowsNestedDirtyAfter() {
        Container nestedDirtyBefore = scenarioNode("child-before",
                SpringTestConfigurer.of(AlphaTestSpec.class, true, false), lt -> {});
        Container parentBefore = new Container(
                new Descriptor("parent-before", Descriptor.Kind.FEATURE, "parent", "feature", null,
                        new Location(1, 1), List.of()),
                2, OnChildFailure.STOP, List.of(),
                arounds(Configuring.middleware(SpringTestConfigurer.of(AlphaTestSpec.class))),
                List.of(), List.of(nestedDirtyBefore));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(2, Clock.systemUTC()).run(parentBefore, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("enclosing scope");
        }

        Container nestedDirtyAfter = scenarioNode("child-after",
                SpringTestConfigurer.of(AlphaTestSpec.class, false, true),
                lt -> assertThat(lt.getInstance(GreetingBean.class).text()).isEqualTo("alpha-prop"));
        Container parentAfter = new Container(
                new Descriptor("parent-after", Descriptor.Kind.FEATURE, "parent", "feature", null,
                        new Location(1, 1), List.of()),
                2, OnChildFailure.STOP, List.of(),
                arounds(Configuring.middleware(SpringTestConfigurer.of(AlphaTestSpec.class))),
                List.of(), List.of(nestedDirtyAfter));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(2, Clock.systemUTC()).run(parentAfter, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }
    }

    @Test
    void isolatesFeatureAndScenarioScopedBeansAndInjectsPlainGlueWithFallbackConfig() {
        int scenarioCreatedBefore = ScenarioTracker.CREATED.get();
        int scenarioDestroyedBefore = ScenarioTracker.DESTROYED.get();
        int featureCreatedBefore = FeatureTracker.CREATED.get();
        int featureClosedBefore = FeatureTracker.CLOSED.get();
        int glueClosedBefore = PlainGlueSteps.CLOSED.get();
        int disposableBefore = DisposableGlueSteps.DESTROYED.get();

        List<Integer> featureIds = Collections.synchronizedList(new ArrayList<>());
        List<Integer> scenarioIds = Collections.synchronizedList(new ArrayList<>());

        Leaf step1 = new Leaf(
                new Descriptor("s1", Descriptor.Kind.STEP, "s1", "scenario", null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(), lt -> {
                    PlainGlueSteps steps = lt.getInstance(PlainGlueSteps.class);
                    assertThat(steps.greeting.text()).isEqualTo("alpha-prop");
                    assertThat(steps.configuration.get("app.runner", String.class)).contains("pickleflow");
                    featureIds.add(lt.getInstance(FeatureTracker.class).id);
                    scenarioIds.add(steps.tracker.id);
                    assertThat(lt.getInstance(DisposableGlueSteps.class).greeting.text()).isEqualTo("alpha-prop");
                    lt.addInstance(String.class, "scoped-only");
                    assertThat(lt.getInstance(String.class)).isEqualTo("scoped-only");
                });
        Leaf step2 = new Leaf(
                new Descriptor("s2", Descriptor.Kind.STEP, "s2", "scenario", null, new Location(3, 1), List.of()),
                List.of(), List.of(), List.of(), lt -> {
                    PlainGlueSteps steps = lt.getInstance(PlainGlueSteps.class);
                    featureIds.add(lt.getInstance(FeatureTracker.class).id);
                    scenarioIds.add(steps.tracker.id);
                    assertThat(lt.findInstance(String.class)).isEmpty();
                });

        Container feature = new Container(
                new Descriptor("feat", Descriptor.Kind.FEATURE, "feat", "feature", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(),
                arounds(Configuring.middleware(SpringTestConfigurer.of(AlphaTestSpec.class))),
                List.of(), List.of(step1, step2));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(feature, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }

        assertThat(featureIds).hasSize(2);
        assertThat(featureIds.get(0)).isEqualTo(featureIds.get(1));
        assertThat(scenarioIds).hasSize(2);
        assertThat(scenarioIds.get(0)).isNotEqualTo(scenarioIds.get(1));
        assertThat(ScenarioTracker.CREATED.get() - scenarioCreatedBefore).isEqualTo(2);
        assertThat(ScenarioTracker.DESTROYED.get() - scenarioDestroyedBefore).isEqualTo(2);
        assertThat(FeatureTracker.CREATED.get() - featureCreatedBefore).isEqualTo(1);
        assertThat(FeatureTracker.CLOSED.get() - featureClosedBefore).isEqualTo(1);
        assertThat(PlainGlueSteps.CLOSED.get() - glueClosedBefore).isEqualTo(2);
        assertThat(DisposableGlueSteps.DESTROYED.get() - disposableBefore).isEqualTo(1);
    }

    /** Glue declaring a bean override, which Spring reads from the test class alone. */
    public static final class OverridingGlue {
        @MockitoBean
        @Nullable GreetingBean greeting;
    }

    /** The test class as glue: Spring prepares the scope's object of it as the test instance. */
    @SpringBootTest(classes = AlphaConfig.class, properties = "greeting.text=alpha-prop")
    public static final class AlphaScenarios {
        final GreetingBean fromConstructor;
        @Autowired
        @Nullable GreetingBean fromField;

        public AlphaScenarios(GreetingBean fromConstructor) {
            this.fromConstructor = fromConstructor;
        }
    }

    @Test
    void theTestClassesGlueObjectIsTheTestInstanceSpringPreparesAndGlueOfTheScopeGetsIt() {
        AtomicReference<AlphaScenarios> seen = new AtomicReference<>();
        Container scenario = scenarioNode("test instance", SpringTestConfigurer.of(AlphaScenarios.class), lt -> {
            AlphaScenarios glue = lt.getInstance(AlphaScenarios.class);
            assertThat(lt.getInstance(AlphaScenarios.class)).isSameAs(glue);
            seen.set(glue);
        });

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(scenario, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        AlphaScenarios glue = seen.get();
        assertThat(glue.fromConstructor.text()).isEqualTo("alpha-prop");
        assertThat(glue.fromField).as("filled by Spring preparing the test instance").isSameAs(glue.fromConstructor);
    }

    @Test
    void glueDeclaringABeanOverrideOutsideTheTestClassFailsTheScenarioSayingWhere() {
        Container scenario = scenarioNode("override", SpringTestConfigurer.of(AlphaTestSpec.class),
                lt -> lt.getInstance(OverridingGlue.class));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(scenario, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("@MockitoBean on " + OverridingGlue.class.getName() + ".greeting")
                    .hasMessageContaining(AlphaTestSpec.class.getName());
        }
    }

    @Test
    void glueGetsTheLifeOfASpringBeanWithoutJoiningTheSharedContext() {
        AtomicReference<FieldInjectedGlue> seen = new AtomicReference<>();
        AtomicReference<PeerGlue> peer = new AtomicReference<>();
        AtomicReference<ConfigurableApplicationContext> context = new AtomicReference<>();
        int destroyedBefore = PeerGlue.DESTROYED.get();
        Container scenario = scenarioNode("beans", SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
            seen.set(lt.getInstance(FieldInjectedGlue.class));
            peer.set(lt.getInstance(PeerGlue.class));
            context.set(lt.getInstance(ConfigurableApplicationContext.class));
        });

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(scenario, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);

            // the context lives until the run ends
            FieldInjectedGlue glue = seen.get();
            assertThat(glue.greeting.text()).isEqualTo("alpha-prop");
            assertThat(glue.text).isEqualTo("alpha-prop");
            assertThat(glue.peer).as("glue injects the glue of its own lifetime").isSameAs(peer.get());
            assertThat(glue.configuration.get("app.runner", String.class)).contains("pickleflow");
            assertThat(glue.beanFactory).isNotNull();
            assertThat(glue.beanFactory.getBean(GreetingBean.class)).isSameAs(glue.greeting);
            assertThat(glue.peerFromBeanFactory).as("glue finds the other glue of its lifetime as a bean")
                    .isSameAs(peer.get());
            assertThat(glue.applicationContext).isSameAs(context.get());
            assertThat(glue.initialized).isTrue();
            assertThat(PeerGlue.DESTROYED.get()).as("@PreDestroy ran when the scenario ended")
                    .isEqualTo(destroyedBefore + 1);
            assertThat(context.get().getBeanFactory().containsBeanDefinition(
                    "pickleflow.glue." + FieldInjectedGlue.class.getName()))
                    .as("the shared cached context is left as it was").isFalse();
        }
    }

    @Test
    void aProxiedScenarioBeanIsTheScenariosOwnAcrossLookupsWhenTheRunIsASpringOneToo() {
        List<Integer> ids = new CopyOnWriteArrayList<>();
        // each step looks its glue up, entering and leaving the lifetime: what was active before must be again
        Action step = lt -> ids.add(lt.getInstance(DraftReadingGlue.class).draft.id());
        Container scenario = new Container(
                new Descriptor("proxied:1", Descriptor.Kind.SCENARIO, "proxied", "scenario", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(Configuring.middleware(SpringTestConfigurer.of(AlphaTestSpec.class))),
                List.of(), List.of(
                        new Leaf(new Descriptor("proxied:2", Descriptor.Kind.STEP, "first", null, null,
                                new Location(2, 1), List.of()), List.of(), List.of(), List.of(), step),
                        new Leaf(new Descriptor("proxied:3", Descriptor.Kind.STEP, "second", null, null,
                                new Location(3, 1), List.of()), List.of(), List.of(), List.of(), step)));

        SpringObjectContainer runContainer = SpringObjectContainer.standalone();
        runContainer.addInstance(Configuration.class,
                RunnerConfigurations.ofMap(Map.of("app.runner", "pickleflow")));
        try (Lifetime run = runContainer.open("run")) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(scenario, run, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        assertThat(ids).hasSize(2);
        assertThat(ids.get(1)).isEqualTo(ids.get(0));
    }

    @Test
    void aScopeRunsAsASpringTestToldHowItEnded() {
        RecordingListener.EVENTS.clear();
        Container passing = scenarioNode("listened-pass", SpringTestConfigurer.of(ListenedTestSpec.class),
                lt -> RecordingListener.EVENTS.add("step"));
        Container failing = scenarioNode("listened-fail", SpringTestConfigurer.of(ListenedTestSpec.class), lt -> {
            throw new IllegalStateException("step broke");
        });
        Container annotationsOnly = scenarioNode("listened-interface",
                SpringTestConfigurer.of(ListenedAnnotationsOnly.class), lt -> RecordingListener.EVENTS.add("step"));

        try (Lifetime root = newRootLifetime()) {
            DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());
            assertThat(engine.run(passing, root, e -> {}).status()).isEqualTo(Status.PASSED);
            assertThat(engine.run(failing, root, e -> {}).status()).isEqualTo(Status.FAILED);
            assertThat(engine.run(annotationsOnly, root, e -> {}).status()).isEqualTo(Status.PASSED);
        }

        assertThat(RecordingListener.EVENTS).containsExactly(
                "beforeTestClass", "prepareTestInstance", "beforeTestMethod listened", "beforeTestExecution",
                "step", "afterTestExecution passed", "afterTestMethod passed", "afterTestClass",
                "beforeTestClass", "prepareTestInstance", "beforeTestMethod listened", "beforeTestExecution",
                "afterTestExecution step broke", "afterTestMethod step broke", "afterTestClass",
                // a test class that cannot be made gets the test class callbacks alone
                "beforeTestClass", "step", "afterTestClass");
    }

    @Test
    void reportsClearErrorsForCommonUserMistakesAndClosedLifetimes() {
        assertThatThrownBy(() -> SpringTestConfigurer.of(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> SpringTestConfigurer.of(int.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SpringTestConfigurer.of(String[].class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SpringTestConfigurer.of(AlphaTestSpec.class).configure(null))
                .isInstanceOf(NullPointerException.class);

        AtomicReference<Lifetime> captured = new AtomicReference<>();
        Container alpha = scenarioNode("mistakes", SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
            captured.set(lt);
            // Missing @Service must NOT be silently instantiated!
            assertThatThrownBy(() -> lt.getInstance(MissingSpringService.class))
                    .isInstanceOf(NoSuchElementException.class)
                    .hasMessageContaining("looks like a Spring bean");
            // Missing constructor dependency names class + param index + type
            assertThatThrownBy(() -> lt.getInstance(MissingDepGlue.class))
                    .isInstanceOf(NoSuchElementException.class)
                    .hasMessageContaining("MissingDepGlue")
                    .hasMessageContaining("parameter 0")
                    .hasMessageContaining("java.lang.Runnable");
            // Multiple constructors without @Autowired or no-arg
            assertThatThrownBy(() -> lt.getInstance(AmbiguousCtorGlue.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("multiple constructors");
            // Circular dependency in plain glue classes
            assertThatThrownBy(() -> lt.getInstance(CircularA.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Circular dependency");
            // Glue constructor exception propagates unwrapped
            assertThatThrownBy(() -> lt.getInstance(ThrowingGlue.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ctor boom: alpha-prop");
        });

        Container duplicate = scenarioNode("dups", SpringTestConfigurer.of(DuplicateBeansTestSpec.class), lt ->
                assertThatThrownBy(() -> lt.getInstance(GreetingBean.class))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("Multiple Spring beans"));

        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(alpha, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(duplicate, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }

        // Operations on closed lifetime fail fast
        Lifetime closed = captured.get();
        closed.close(); // idempotent
        assertThatThrownBy(() -> closed.getInstance(GreetingBean.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.findInstance(GreetingBean.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.addInstance(String.class, "x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.open("scenario")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(closed::enter).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.onClose(() -> {})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void isolatesNestedDifferentSpringContextAndDirtiesSharedContextAcrossDistinctTestClasses() {
        // 1) Cross-context isolation: parent Alpha context must NOT leak Spring beans into child Beta context,
        //    while runner Configuration and explicit addInstance(...) still propagate cleanly.
        record ExplicitTag(String value) {}

        Container childBeta = scenarioNode("child-beta", SpringTestConfigurer.of(BetaTestSpec.class), lt -> {
            assertThat(lt.getInstance(GreetingBean.class).text()).isEqualTo("beta-prop");
            Configuration cfg = lt.getInstance(Configuration.class);
            assertThat(cfg.get("greeting.text", String.class)).contains("beta-prop");
            assertThat(cfg.get("app.runner", String.class)).contains("pickleflow");
            assertThat(lt.getInstance(ExplicitTag.class).value()).isEqualTo("from-parent");
            // Shadowing on child does not mutate parent
            lt.addInstance(ExplicitTag.class, new ExplicitTag("from-child"));
            assertThat(lt.getInstance(ExplicitTag.class).value()).isEqualTo("from-child");
            // Alpha-only bean must NOT leak into Beta context via getInstance or findInstance
            assertThatThrownBy(() -> lt.getInstance(FeatureTracker.class))
                    .isInstanceOf(NoSuchElementException.class);
            assertThat(lt.findInstance(FeatureTracker.class)).isEmpty();
        });
        AtomicReference<String> parentTagAfterChild = new AtomicReference<>();
        Container parentAlpha = new Container(
                new Descriptor("parent-alpha", Descriptor.Kind.FEATURE, "parent-alpha", "feature", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(),
                arounds(Configuring.middleware(SpringTestConfigurer.of(AlphaTestSpec.class))),
                List.of(),
                List.of(
                        new Leaf(new Descriptor("p1", Descriptor.Kind.STEP, "p1", null, null,
                                new Location(2, 1), List.of()),
                                List.of(), List.of(), List.of(),
                                lt -> lt.addInstance(ExplicitTag.class, new ExplicitTag("from-parent"))),
                        childBeta,
                        new Leaf(new Descriptor("p2", Descriptor.Kind.STEP, "p2", null, null,
                                new Location(3, 1), List.of()),
                                List.of(), List.of(), List.of(),
                                lt -> parentTagAfterChild.set(lt.getInstance(ExplicitTag.class).value()))));

        // 2) Distinct test class sharing AlphaConfig's MergedContextConfiguration with BEFORE_CLASS dirtying
        AtomicInteger alphaId = new AtomicInteger();
        AtomicInteger otherDirtyId = new AtomicInteger();
        Container firstAlpha = scenarioNode("first-alpha", SpringTestConfigurer.of(AlphaTestSpec.class),
                lt -> alphaId.set(lt.getInstance(IdentityBean.class).id));
        Container secondDirty = scenarioNode("other-dirty", SpringTestConfigurer.of(AlphaOtherDirtyBeforeSpec.class),
                lt -> otherDirtyId.set(lt.getInstance(IdentityBean.class).id));

        Container run = new Container(
                new Descriptor("run-iso", Descriptor.Kind.RUN, "run-iso", "run", null, Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(),
                List.of(parentAlpha, firstAlpha, secondDirty));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        assertThat(parentTagAfterChild.get()).isEqualTo("from-parent");
        assertThat(otherDirtyId.get()).isNotEqualTo(alphaId.get());
    }

    @Test
    void clearCacheEvictsIdleContextsAndDefersClosingActiveContexts() {
        AtomicReference<ApplicationContext> activeCtx = new AtomicReference<>();
        AtomicInteger beforeId = new AtomicInteger();
        AtomicInteger afterId = new AtomicInteger();

        Container active = scenarioNode("clear-active", SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
            activeCtx.set(lt.getInstance(ApplicationContext.class));
            beforeId.set(lt.getInstance(IdentityBean.class).id);
            SpringTestConfigurer.clearCache();
            assertThat(((ConfigurableApplicationContext) activeCtx.get()).isActive()).isTrue();
        });
        Container next = scenarioNode("clear-next", SpringTestConfigurer.of(AlphaTestSpec.class),
                lt -> afterId.set(lt.getInstance(IdentityBean.class).id));

        Container run = new Container(
                new Descriptor("run-clear", Descriptor.Kind.RUN, "run-clear", "run", null,
                        Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(active, next));

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        assertThat(((ConfigurableApplicationContext) activeCtx.get()).isActive()).isFalse();
        assertThat(afterId.get()).isNotEqualTo(beforeId.get());
    }

    @Test
    void releasesTheContextWhenConfigureFailsAfterAcquiringIt() {
        AtomicReference<ApplicationContext> ctx = new AtomicReference<>();
        Container first = scenarioNode("failed-configure", SpringTestConfigurer.of(FailedConfigureTestSpec.class),
                lt -> ctx.set(lt.getInstance(ApplicationContext.class)));
        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(first, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }

        Lifetime closed = newRootLifetime();
        closed.close();
        assertThatThrownBy(() -> SpringTestConfigurer.of(FailedConfigureTestSpec.class)
                .configure(scenarioScope(closed)))
                .isInstanceOf(IllegalStateException.class);

        // An idle context closes on clearCache(); a leaked lease would keep it open
        SpringTestConfigurer.clearCache();
        assertThat(((ConfigurableApplicationContext) ctx.get()).isActive()).isFalse();
    }

    @Test
    void registersPickleFlowScopesOnceOnASharedContext() {
        AtomicReference<ApplicationContext> ctx = new AtomicReference<>();
        Set<Object> scopes = ConcurrentHashMap.newKeySet();
        List<Node> scenarios = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            scenarios.add(scenarioNode("scopes-" + i, SpringTestConfigurer.of(AlphaTestSpec.class), lt -> {
                ConfigurableApplicationContext context = (ConfigurableApplicationContext)
                        lt.getInstance(ApplicationContext.class);
                ctx.set(context);
                scopes.add(context.getBeanFactory().getRegisteredScope(SpringObjectContainer.SCENARIO_SCOPE));
            }));
        }
        Container run = new Container(
                new Descriptor("run-scopes", Descriptor.Kind.RUN, "run-scopes", "run", null,
                        Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), scenarios);
        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }
        assertThat(scopes).hasSize(1);
    }

    private static ConfigurationScope scenarioScope(Lifetime lifetime) {
        Node node = new Leaf(new Descriptor("direct:1", Descriptor.Kind.SCENARIO, "direct", "scenario", null,
                new Location(1, 1), List.of()), List.of(), List.of(), List.of(), lt -> {});
        return new ConfigurationScope() {
            @Override
            public Node node() {
                return node;
            }

            @Override
            public Lifetime lifetime() {
                return lifetime;
            }

            @Override
            public @Nullable Status status() {
                return null;
            }

            @Override
            public @Nullable Throwable failure() {
                return null;
            }

            @Override
            public void onRunEnd(AutoCloseable resource) {
                // run directly, with no run to end
            }

            @Override
            public void runIn(Lifetime given) {
                throw new AssertionError("a failed configure() must not give the scope a lifetime");
            }
        };
    }

    private static List<Around> arounds(Middleware... middleware) {
        return Arrays.stream(middleware).map(m -> new Around("around", Around.Kind.AROUND, m)).toList();
    }
}
