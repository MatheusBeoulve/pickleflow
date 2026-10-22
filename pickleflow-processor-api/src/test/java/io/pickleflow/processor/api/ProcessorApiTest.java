package io.pickleflow.processor.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.TestNode;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProcessorApiTest {

    record ScenarioOutcome(Instant timestamp, Scenario scenario, Status status) implements Event {}

    @Meta(targets = {MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts() default 1;
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @Step(kind = StepType.Kind.GIVEN)
    @interface Given {
        String value();
    }

    @Where("@smoke AND NOT @wip")
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD})
    @interface FastSmoke {}

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Group(strategy = Group.Strategy.SERIAL)
    @Retention(RetentionPolicy.RUNTIME)
    @interface ResourceLock {
        String value();
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Group(strategy = Group.Strategy.POOL, concurrency = 4)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Browser {
        String value();
    }

    record RetrySpec(int maxAttempts) implements Retry {
        @Override
        public Class<? extends Annotation> annotationType() {
            return Retry.class;
        }
    }

    @ParameterType(value = "cents", regexps = {"\\d+", "0"}, description = "Monetary amount in cents")
    static final class CentsConverter implements ParameterConverter<Integer> {
        @Override
        public Integer convert(String value, Context context) {
            int multiplier = context.configuration().get("cents.multiplier", Integer.class).orElse(1);
            return Integer.parseInt(value) * multiplier;
        }
    }

    @DocStringType({"json", "application/json"})
    static final class JsonMapConverter implements DocStringConverter<Map<String, String>> {
        @Override
        public Map<String, String> convert(DocString docString, Context context) {
            return Map.of("contentType", docString.contentType(), "content", docString.content());
        }
    }

    @DataTableType
    static final class KeyValueTableConverter implements DataTableConverter<Map<String, String>> {
        @Override
        public Map<String, String> convert(DataTable table, Context context) {
            return table.asMap();
        }
    }

    static final class OutcomeListener {
        private final List<String> trace = new ArrayList<>();

        void onOutcome(ScenarioOutcome event, int order) {
            trace.add(order + ":" + event.status());
        }

        List<String> trace() {
            return trace;
        }
    }

    @Glue
    @Where("@checkout")
    @Group(value = "checkout-pool", strategy = Group.Strategy.POOL, concurrency = 4)
    static final class SampleSteps {

        @Step(value = "a cart worth {cents}", kind = StepType.Kind.GIVEN, description = "Seeds cart total")
        @Step(value = "the shopper starts with {cents}", kind = StepType.Kind.GIVEN)
        void seedCart() {
        }

        @Given("an empty cart")
        void emptyCart() {
        }

        @FastSmoke
        @Where("@Retry(maxAttempts >= 2)")
        @Middleware(scope = Middleware.Scope.SUITE, order = -200)
        @Middleware(scope = Middleware.Scope.FEATURE, order = -150)
        @Middleware(scope = Middleware.Scope.GROUP, order = -125)
        @Middleware(scope = Middleware.Scope.WORKER, order = -110)
        @Middleware(scope = Middleware.Scope.SCENARIO, order = -100)
        @Middleware(scope = Middleware.Scope.STEP, order = 10)
        void aroundExecution(Context context, Invocation next) throws Throwable {
            next.proceed(context);
        }

        @Where("@smoke")
        @OnEvent(order = 10)
        @OnEvent(order = 20)
        void onScenarioOutcome(ScenarioOutcome event) {
        }

        @ParameterType(regexps = {"[A-Z]{3}"}, description = "ISO currency code")
        String currency(String code) {
            return code;
        }

        @DocStringType("xml")
        String xmlPayload(String body) {
            return body;
        }

        @DataTableType
        List<Map<String, String>> rows(DataTable table) {
            return table.asMaps();
        }
    }

    @Glue(_visibility = Glue.Visibility.LIBRARY)
    static final class LibrarySteps {

        @Group(value = "smoke", strategy = Group.Strategy.PARALLEL)
        void defaultSpec() {
        }
    }

    @Test
    void annotationsRetainExtendedGherkinSchemaMetadata() throws NoSuchMethodException {
        Glue projectGlue = SampleSteps.class.getAnnotation(Glue.class);
        assertThat(projectGlue._visibility()).isEqualTo(Glue.Visibility.PROJECT);
        assertThat(LibrarySteps.class.getAnnotation(Glue.class)._visibility()).isEqualTo(Glue.Visibility.LIBRARY);
        assertThat(SampleSteps.class.getAnnotation(Where.class).value()).isEqualTo("@checkout");

        Group classGroup = SampleSteps.class.getAnnotation(Group.class);
        assertThat(classGroup.value()).isEqualTo("checkout-pool");
        assertThat(classGroup.strategy()).isEqualTo(Group.Strategy.POOL);
        assertThat(classGroup.concurrency()).isEqualTo(4);
        Group methodGroup = LibrarySteps.class.getDeclaredMethod("defaultSpec").getAnnotation(Group.class);
        assertThat(methodGroup.value()).isEqualTo("smoke");
        assertThat(methodGroup.strategy()).isEqualTo(Group.Strategy.PARALLEL);
        assertThat(methodGroup.concurrency()).isZero();
        assertThat(ResourceLock.class.getAnnotation(Group.class).strategy()).isEqualTo(Group.Strategy.SERIAL);
        Group browserGroup = Browser.class.getAnnotation(Group.class);
        assertThat(browserGroup.strategy()).isEqualTo(Group.Strategy.POOL);
        assertThat(browserGroup.concurrency()).isEqualTo(4);

        assertThat(GlueScanPackage.class.getAnnotation(Target.class).value())
                .containsExactly(ElementType.PACKAGE);
        assertThat(GlueScanPackage.class.getDeclaredMethod("recursive").getDefaultValue()).isEqualTo(true);
        assertThat(GlueScanPackage.class.getDeclaredMethod("_visibility").getDefaultValue())
                .isEqualTo(Glue.Visibility.PROJECT);

        Method seedCart = SampleSteps.class.getDeclaredMethod("seedCart");
        Step[] steps = seedCart.getAnnotationsByType(Step.class);
        assertThat(steps).hasSize(2);
        assertThat(steps[0].value()).isEqualTo("a cart worth {cents}");
        assertThat(steps[0].kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(steps[0].description()).isEqualTo("Seeds cart total");

        Step metaStep = Given.class.getAnnotation(Step.class);
        assertThat(metaStep.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(metaStep.value()).isEmpty();

        Method aroundMethod = SampleSteps.class.getDeclaredMethod("aroundExecution", Context.class, Invocation.class);
        Middleware[] middlewares = aroundMethod.getAnnotationsByType(Middleware.class);
        assertThat(middlewares).hasSize(6);
        assertThat(middlewares[0].scope()).isEqualTo(Middleware.Scope.SUITE);
        assertThat(middlewares[0].order()).isEqualTo(-200);
        assertThat(middlewares[1].scope()).isEqualTo(Middleware.Scope.FEATURE);
        assertThat(middlewares[1].order()).isEqualTo(-150);
        assertThat(middlewares[2].scope()).isEqualTo(Middleware.Scope.GROUP);
        assertThat(middlewares[2].order()).isEqualTo(-125);
        assertThat(middlewares[3].scope()).isEqualTo(Middleware.Scope.WORKER);
        assertThat(middlewares[3].order()).isEqualTo(-110);
        assertThat(middlewares[4].scope()).isEqualTo(Middleware.Scope.SCENARIO);
        assertThat(middlewares[4].order()).isEqualTo(-100);
        assertThat(middlewares[5].scope()).isEqualTo(Middleware.Scope.STEP);
        assertThat(middlewares[5].order()).isEqualTo(10);
        assertThat(aroundMethod.getAnnotation(Where.class).value()).isEqualTo("@Retry(maxAttempts >= 2)");
        assertThat(aroundMethod.isAnnotationPresent(FastSmoke.class)).isTrue();
        assertThat(FastSmoke.class.getAnnotation(Where.class).value()).isEqualTo("@smoke AND NOT @wip");

        Method onOutcome = SampleSteps.class.getDeclaredMethod("onScenarioOutcome", ScenarioOutcome.class);
        OnEvent[] events = onOutcome.getAnnotationsByType(OnEvent.class);
        assertThat(events).hasSize(2);
        assertThat(events[0].order()).isEqualTo(10);
        assertThat(onOutcome.getAnnotation(Where.class).value()).isEqualTo("@smoke");

        ParameterType classParam = CentsConverter.class.getAnnotation(ParameterType.class);
        assertThat(classParam.value()).isEqualTo("cents");
        assertThat(classParam.regexps()).containsExactly("\\d+", "0");
        assertThat(classParam.description()).isEqualTo("Monetary amount in cents");

        assertThat(JsonMapConverter.class.getAnnotation(DocStringType.class).value())
                .containsExactly("json", "application/json");
        assertThat(KeyValueTableConverter.class.isAnnotationPresent(DataTableType.class)).isTrue();
    }

    @Test
    void bridgeContractsWireSuitesMiddlewareDiEventsTagConverterAndConverters() throws Throwable {
        StubEvents events = new StubEvents();
        Context ctx = stubContext(events);
        OutcomeListener listenerBean = new OutcomeListener();
        ctx.objects().register(OutcomeListener.class, listenerBean);

        StepNode stepNode = StepNode.given("scenario metadata");
        Scenario scenario = Scenario.builder().name("Pay order").addStep(stepNode).build();
        Rule rule = Rule.builder().name("Payments").addScenario(scenario).build();
        Feature feature = Feature.builder().name("Checkout").addRule(rule).build();
        List<String> mwTrace = new ArrayList<>();

        GlueProvider provider = () -> GlueDefinition.builder()
                .glue(SampleSteps.class)
                .parameterType(io.pickleflow.gherkin.model.step.ParameterType.of("cents", "\\d+", "int"))
                .groupTag(Browser.class, "Browser", "", Group.Strategy.POOL, 4)
                .middleware(Middleware.Scope.SCENARIO, -100, (c, target, next) -> {
                    mwTrace.add("scenario-before:" + c.name());
                    next.proceed(c);
                })
                .step(StepType.of("sample#seed", StepType.Kind.GIVEN, "scenario metadata"),
                        (c, call) -> c.objects().register(Scenario.class, call.scenario()))
                .onEvent(ScenarioOutcome.class, 20, (outcome, objects) ->
                        objects.get(OutcomeListener.class).orElseThrow().onOutcome(outcome, 20))
                .onEvent(ScenarioOutcome.class, 10, (outcome, objects) ->
                        objects.get(OutcomeListener.class).orElseThrow().onOutcome(outcome, 10))
                .build();

        GlueDefinition merged = GlueDefinition.merge(List.of(provider.definition(), GlueDefinition.empty()));
        assertThat(merged.glueClasses()).containsExactly(SampleSteps.class);
        assertThat(merged.parameterTypes()).hasSize(1);
        assertThat(merged.groupTags()).hasSize(1);
        assertThat(merged.middlewares()).hasSize(1);
        assertThat(merged.steps()).hasSize(1);

        List<SpecificationEvent> specEvents = new ArrayList<>();
        events.subscribe(SpecificationEvent.class, 0, specEvents::add);
        merged.registerEvents(events, ctx.objects());

        SuiteFactory factory = new StubSuiteFactory();
        Suite scenarioSuite = factory.serial(scenario.name())
                .around(-100, (c, next) -> merged.middlewares().get(0).middleware()
                        .execute(c, new StubScopeTarget(feature, rule, scenario, null), next))
                .aroundEach(0, (c, next) -> {
                    mwTrace.add("step:" + c.name());
                    next.proceed(c);
                })
                .add("Given scenario metadata", c -> merged.steps().get(0).invoker()
                        .invoke(c, new StubStepCall(feature, rule, scenario, stepNode)));
        Suite browserPool = factory.pool("chrome", 2)
                .aroundWorker(-110, (c, next) -> {
                    mwTrace.add("worker-before:" + c.name());
                    next.proceed(c);
                })
                .add(scenarioSuite);
        Suite featureSuite = factory.parallel(feature.name())
                .around(-150, (c, next) -> {
                    mwTrace.add("feature-before:" + c.name());
                    next.proceed(c);
                })
                .add(browserPool);
        Suite rootSuite = factory.serial("CheckoutSuite")
                .around(-200, (c, next) -> {
                    mwTrace.add("suite-before:" + c.name());
                    next.proceed(c);
                })
                .add(featureSuite);

        assertThat(rootSuite.run(ctx)).isEqualTo(Status.PASSED);
        assertThat(ctx.objects().get(Scenario.class)).contains(scenario);
        assertThat(mwTrace).containsExactly(
                "suite-before:CheckoutSuite",
                "feature-before:Checkout",
                "worker-before:chrome#1",
                "scenario-before:Pay order",
                "step:Given scenario metadata");

        events.publish(new ScenarioOutcome(Instant.now(), scenario, Status.PASSED));
        assertThat(listenerBean.trace()).containsExactly("10:PASSED", "20:PASSED");

        Instant now = Instant.now();
        events.publish(new SpecificationEvent.SuiteStarted(now, "CheckoutSuite", List.of(feature)));
        events.publish(new SpecificationEvent.FeatureStarted(now, feature));
        events.publish(new SpecificationEvent.ScenarioStarted(now, feature, rule, scenario));
        events.publish(new SpecificationEvent.StepStarted(now, feature, rule, scenario, stepNode));
        events.publish(new SpecificationEvent.StepFinished(now, feature, rule, scenario, stepNode,
                Status.PASSED, Duration.ofMillis(2), null));
        events.publish(new SpecificationEvent.ScenarioFinished(now, feature, rule, scenario,
                Status.PASSED, Duration.ofMillis(5), null));
        events.publish(new SpecificationEvent.FeatureFinished(now, feature,
                Status.PASSED, Duration.ofMillis(7), null));
        events.publish(new SpecificationEvent.SuiteFinished(now, "CheckoutSuite", List.of(feature),
                Status.PASSED, Duration.ofMillis(10), null));
        assertThat(specEvents).hasSize(8);

        assertThatThrownBy(() -> new SpecificationEvent.SuiteStarted(now, null, List.of(feature)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SpecificationEvent.SuiteStarted(now, "CheckoutSuite", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SpecificationEvent.SuiteFinished(now, "CheckoutSuite", List.of(feature),
                Status.PASSED, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SpecificationEvent.FeatureStarted(now, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SpecificationEvent.StepFinished(now, feature, null, scenario, stepNode,
                Status.PASSED, null, null))
                .isInstanceOf(NullPointerException.class);

        TagType retryType = new TagType(Retry.class.getName(), "Retry", List.of(), "", List.of(MetaTarget.SCENARIO),
                false, "", List.of(TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 1)));
        TagConverter<Retry> tagConverter = (tag, context) -> {
            Object raw = TagValues.values(retryType, tag).getOrDefault("maxAttempts", 1);
            return new RetrySpec(((Number) raw).intValue());
        };
        Converter<Tag, Retry> genericTagConverter = tagConverter;
        Retry bound = genericTagConverter.convert(Tag.of("Retry", 3), ctx);
        assertThat(bound.maxAttempts()).isEqualTo(3);

        Converter<String, Integer> cents = new CentsConverter();
        Converter<DocString, Map<String, String>> docStrings = new JsonMapConverter();
        Converter<DataTable, Map<String, String>> dataTables = new KeyValueTableConverter();

        assertThat(cents.convert("250", ctx)).isEqualTo(25000);
        assertThat(docStrings.convert(DocString.of("json", "{}"), ctx))
                .containsEntry("contentType", "json");
        assertThat(dataTables.convert(
                DataTable.builder().addRow("a", "b").addRow("1", "2").build(), ctx))
                .containsEntry("a", "b");

        List<Class<?>> autoRegistered = new ArrayList<>();
        ObjectFactory registeringFactory = new ObjectFactory() {
            private final Map<Class<?>, Object> instances = new HashMap<>();

            @Override public <T> Optional<T> get(Class<T> type) { return Optional.ofNullable(type.cast(instances.get(type))); }
            @Override public <T> Optional<T> get(Class<T> type, String name) { return Optional.empty(); }
            @Override public void register(Class<?> type) {
                autoRegistered.add(type);
                instances.putIfAbsent(type, new OutcomeListener());
            }
            @Override public <T> void register(Class<T> type, T instance) { instances.put(type, instance); }
            @Override public <T> void register(Class<T> type, String name, T instance) {}
            @Override public ObjectFactory openScope() { return this; }
            @Override public void close() {}
        };
        OutcomeListener resolved = GlueDefinition.resolve(registeringFactory, OutcomeListener.class);
        assertThat(autoRegistered).containsExactly(OutcomeListener.class);
        assertThat(GlueDefinition.resolve(registeringFactory, OutcomeListener.class)).isSameAs(resolved);

        StubEvents ownerEvents = new StubEvents();
        ObjectFactory ownerFactory = new ObjectFactory() {
            private final Map<Class<?>, Object> instances = new HashMap<>();

            @Override public <T> Optional<T> get(Class<T> type) { return Optional.ofNullable(type.cast(instances.get(type))); }
            @Override public <T> Optional<T> get(Class<T> type, String name) { return Optional.empty(); }
            @Override public void register(Class<?> type) { instances.putIfAbsent(type, new OutcomeListener()); }
            @Override public <T> void register(Class<T> type, T instance) { instances.put(type, instance); }
            @Override public <T> void register(Class<T> type, String name, T instance) {}
            @Override public ObjectFactory openScope() { return this; }
            @Override public void close() {}
        };
        GlueDefinition ownerEventDef = GlueDefinition.builder()
                .onEvent(ScenarioOutcome.class, 0, OutcomeListener.class, (outcome, objects) ->
                        GlueDefinition.resolve(objects, OutcomeListener.class).onOutcome(outcome, 0))
                .build();
        ownerEventDef.registerEvents(ownerEvents, ownerFactory);
        assertThat(ownerFactory.get(OutcomeListener.class)).isPresent();
        ownerEvents.publish(new ScenarioOutcome(now, scenario, Status.PASSED));
        assertThat(ownerFactory.get(OutcomeListener.class).orElseThrow().trace()).containsExactly("0:PASSED");
    }

    private record StubScopeTarget(Feature feature, Rule rule, Scenario scenario, Tag groupTag)
            implements ScopeTarget {
        @Override
        public Tag requireTag(String name, String... aliases) {
            return EffectiveTags.of(feature, rule, scenario).stream()
                    .filter(t -> t.matchesName(name))
                    .findFirst()
                    .orElseThrow();
        }
    }

    private record StubStepCall(Feature feature, Rule rule, Scenario scenario, StepNode step)
            implements StepCall {
        @Override public String capture(int index) { return ""; }
        @Override public String unquotedCapture(int index) { return ""; }
        @Override public DataTable dataTable() { return step.dataTable(); }
        @Override public DocString docString() { return step.docString(); }
        @Override public Tag requireTag(String name, String... aliases) {
            return EffectiveTags.of(feature, rule, scenario).stream()
                    .filter(t -> t.matchesName(name))
                    .findFirst()
                    .orElseThrow();
        }
    }

    private static Context stubContext(EventPublisher events) {
        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return "cents.multiplier".equals(key) ? Optional.of(clazz.cast(100)) : Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        ObjectFactory objects = mapFactory();
        ExpressionEngine engine = new ExpressionEngine() {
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
                return config;
            }

            @Override
            public ObjectFactory objects() {
                return objects;
            }

            @Override
            public ExpressionEngine expressions() {
                return engine;
            }

            @Override
            public EventPublisher events() {
                return events;
            }
        };
    }

    private static final class StubSuiteFactory implements SuiteFactory {

        @Override
        public Suite serial(String name) {
            return new StubSuite(name);
        }

        @Override
        public Suite parallel(String name) {
            return new StubSuite(name);
        }

        @Override
        public Suite pool(String name, int maxConcurrency) {
            return new StubSuite(name);
        }
    }

    private static final class StubSuite implements Suite {

        private record Ordered(int order, io.pickleflow.platform.api.Middleware mw) {}

        private record Entry(String name, Invocation invocation) {}

        private final String name;
        private final List<Ordered> suiteMiddlewares = new ArrayList<>();
        private final List<Ordered> workerMiddlewares = new ArrayList<>();
        private final List<Ordered> childMiddlewares = new ArrayList<>();
        private final List<Entry> entries = new ArrayList<>();

        private StubSuite(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Suite around(int order, io.pickleflow.platform.api.Middleware middleware) {
            suiteMiddlewares.add(new Ordered(order, middleware));
            return this;
        }

        @Override
        public Suite aroundWorker(int order, io.pickleflow.platform.api.Middleware middleware) {
            workerMiddlewares.add(new Ordered(order, middleware));
            return this;
        }

        @Override
        public Suite aroundEach(int order, io.pickleflow.platform.api.Middleware middleware) {
            childMiddlewares.add(new Ordered(order, middleware));
            return this;
        }

        @Override
        public Suite add(TestNode child) {
            entries.add(new Entry(child.name(), child));
            return this;
        }

        @Override
        public Suite add(String actionName, Invocation invocation) {
            entries.add(new Entry(actionName, invocation));
            return this;
        }

        @Override
        public void proceed(Context context) throws Throwable {
            Invocation workerTerminal = ctx -> {
                for (Entry entry : entries) {
                    chain(childMiddlewares, entry.invocation()).proceed(namedContext(ctx, entry.name()));
                }
            };
            Invocation groupTerminal = ctx -> {
                if (workerMiddlewares.isEmpty()) {
                    workerTerminal.proceed(ctx);
                } else {
                    chain(workerMiddlewares, workerTerminal).proceed(namedContext(ctx, name + "#1"));
                }
            };
            chain(suiteMiddlewares, groupTerminal).proceed(namedContext(context, name));
        }

        @Override
        public Status run(Context context) {
            boolean[] proceeded = {false};
            try (ObjectFactory scope = context.objects().openScope()) {
                Invocation workerTerminal = ctx -> {
                    for (Entry entry : entries) {
                        chain(childMiddlewares, entry.invocation()).proceed(namedContext(ctx, entry.name()));
                    }
                };
                Invocation groupTerminal = ctx -> {
                    proceeded[0] = true;
                    if (workerMiddlewares.isEmpty()) {
                        workerTerminal.proceed(ctx);
                    } else {
                        try (ObjectFactory workerScope = ctx.objects().openScope()) {
                            chain(workerMiddlewares, workerTerminal)
                                    .proceed(scopedContext(ctx, name + "#1", workerScope));
                        }
                    }
                };
                chain(suiteMiddlewares, groupTerminal).proceed(scopedContext(context, name, scope));
                return proceeded[0] ? Status.PASSED : Status.SKIPPED;
            } catch (Throwable failure) {
                return Status.FAILED;
            }
        }

        private static Invocation chain(List<Ordered> list, Invocation terminal) {
            List<Ordered> sorted = list.stream().sorted(Comparator.comparingInt(Ordered::order)).toList();
            Invocation current = terminal;
            for (int i = sorted.size() - 1; i >= 0; i--) {
                io.pickleflow.platform.api.Middleware mw = sorted.get(i).mw();
                Invocation next = current;
                current = ctx -> mw.execute(ctx, next);
            }
            return current;
        }

        private static Context namedContext(Context delegate, String name) {
            return scopedContext(delegate, name, delegate.objects());
        }

        private static Context scopedContext(Context delegate, String name, ObjectFactory scope) {
            return new Context() {
                @Override
                public String name() {
                    return name;
                }

                @Override
                public Configuration configuration() {
                    return delegate.configuration();
                }

                @Override
                public ObjectFactory objects() {
                    return scope;
                }

                @Override
                public ExpressionEngine expressions() {
                    return delegate.expressions();
                }

                @Override
                public EventPublisher events() {
                    return delegate.events();
                }
            };
        }
    }

    private static final class StubEvents implements EventPublisher, EventSource {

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
                    .filter(sub -> sub.type().isInstance(event))
                    .sorted(Comparator.<Subscription<?>>comparingInt(Subscription::order)
                            .thenComparingLong(Subscription::seq))
                    .forEach(sub -> sub.notifyIfMatches(event));
        }

        @Override
        public synchronized <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
            subscriptions.add(new Subscription<>(type, order, nextSeq++, listener));
        }
    }

    private static ObjectFactory mapFactory() {
        return new ObjectFactory() {
            private final Map<Class<?>, Object> byType = new HashMap<>();

            @Override
            public <T> Optional<T> get(Class<T> type) {
                return Optional.ofNullable(type.cast(byType.get(type)));
            }

            @Override
            public <T> Optional<T> get(Class<T> type, String name) {
                return Optional.empty();
            }

            @Override
            public void register(Class<?> type) {
            }

            @Override
            public <T> void register(Class<T> type, T instance) {
                byType.put(type, type.cast(instance));
            }

            @Override
            public <T> void register(Class<T> type, String name, T instance) {
            }

            @Override
            public ObjectFactory openScope() {
                return this;
            }

            @Override
            public void close() {
            }
        };
    }
}
