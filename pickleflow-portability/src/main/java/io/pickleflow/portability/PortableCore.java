package io.pickleflow.portability;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.ConfigurationSource;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.edit.GherkinDocument;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.Node;
import io.pickleflow.processor.api.CompiledFeature;
import io.pickleflow.processor.api.Converter;
import io.pickleflow.processor.api.DataTableConverter;
import io.pickleflow.processor.api.DocStringConverter;
import io.pickleflow.processor.api.FeatureBuilder;
import io.pickleflow.processor.api.GherkinNode;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.Hook;
import io.pickleflow.processor.api.ParameterConverter;
import io.pickleflow.processor.api.SpecificationEvent;
import io.pickleflow.processor.api.StepAction;
import io.pickleflow.processor.api.SuiteGlue;
import io.pickleflow.processor.api.TagConverter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Compile and runtime portability check for PickleFlow's redesigned APIs. TeaVM compiles everything reachable from
 * {@link #main(String[])} into WebAssembly GC, which fails if any API type depends on forbidden JVM facilities
 * (reflection, {@code ServiceLoader}, class loaders, threads, files, missing JDK APIs), and Node runs the resulting
 * module to verify runtime semantics.
 */
@NullMarked
public final class PortableCore {

    @Meta(targets = {MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts() default 1;
    }

    private record RetrySpec(int maxAttempts) implements Retry {
        @Override
        public Class<? extends Annotation> annotationType() {
            return Retry.class;
        }
    }

    private record StepOutcome(Instant timestamp, String step, Status status) implements Event {}

    private PortableCore() {}

    /**
     * @param args unused
     */
    public static void main(String[] args) {
        int score = 0;

        // 1. pickleflow-config-api
        Configuration config = new PortableConfig(Map.of(
                "cents.multiplier", 100,
                "tags", List.of("smoke", "fast")));
        ConfigurationSource configSource = new ConfigurationSource() {
            @Override
            public boolean accepts(URI uri) {
                return "mem".equals(uri.getScheme());
            }

            @Override
            public Configuration get(URI uri) {
                return config;
            }
        };
        URI cfgUri = URI.create("mem://portable");
        check(configSource.accepts(cfgUri)
                && configSource.get(cfgUri).get("cents.multiplier", Integer.class).orElse(0) == 100
                && config.getList("tags", String.class).equals(List.of("smoke", "fast")),
                "config-api");
        score++;

        // 2. pickleflow-expression-api
        ExpressionEngine expressions = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                if (context.restricted() && expression.contains("T(")) {
                    throw new ExpressionException("restricted");
                }
                Object value = context.variable(expression).or(() -> context.bean(expression)).orElse(null);
                return Optional.ofNullable(value).map(clazz::cast);
            }
        };
        ExpressionContext openExpr = exprContext(Map.of("tier", "gold"), Map.of("clock", "utc"), false);
        ExpressionContext restrictedExpr = exprContext(Map.of(), Map.of(), true);
        boolean rejectedRestricted = false;
        try {
            expressions.evaluate("T(System)", restrictedExpr, Object.class);
        } catch (ExpressionException expected) {
            rejectedRestricted = true;
        }
        check(expressions.evaluate("tier", openExpr, String.class).orElse("").equals("gold")
                && expressions.evaluate("clock", openExpr, String.class).orElse("").equals("utc")
                && rejectedRestricted,
                "expression-api");
        score++;

        // 3. pickleflow-gherkin-model
        Tag featureTag = Tag.of("smoke");
        Tag ruleTag = Tag.builder("owner").attribute("team", "payments").build();
        Tag retryTag = Tag.of("Retry", Map.of("maxAttempts", 3));
        StepNode stepNode = StepNode.given("a cart worth 250")
                .toBuilder()
                .dataTable(DataTable.builder().addRow("sku", "qty").addRow("BOOK-1", "2").build())
                .docString(DocString.of("json", "{\"currency\":\"USD\"}"))
                .line(10)
                .column(5)
                .build();
        Scenario scenario = Scenario.builder()
                .name("Checkout order")
                .tags(List.of(retryTag))
                .steps(List.of(stepNode))
                .line(8)
                .column(3)
                .build();
        Rule rule = Rule.builder().name("Payments").tags(List.of(ruleTag)).scenarios(List.of(scenario)).build();
        Feature feature = Feature.builder()
                .name("Storefront")
                .sourceUri(URI.create("classpath:features/storefront.feature"))
                .tags(List.of(featureTag))
                .rules(List.of(rule))
                .build();
        TagType retryType = new TagType(
                Retry.class.getName(),
                "Retry",
                List.of("Retries"),
                "Retries flaky scenarios",
                List.of(MetaTarget.SCENARIO),
                false,
                "",
                List.of(TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 1)));
        StepType stepType = new StepType(
                "CartSteps#seed",
                StepType.Kind.GIVEN,
                "a cart worth {cents}",
                StepType.PatternKind.EXPRESSION,
                List.of(StepType.Parameter.of("cents", "Integer")),
                StepType.Argument.DATA_TABLE,
                "Seeds cart",
                "");
        ParameterTypeSchema paramType = ParameterTypeSchema.of("cents", "\\d+", "Integer");
        GherkinVocabulary vocab = GherkinVocabulary.standard().toBuilder()
                .dialects(GherkinDialects.builtIn())
                .tagType(retryType)
                .stepType(stepType)
                .parameterType(paramType)
                .docStringTypes(List.of("json"))
                .build();
        Vocabularies.Reading roundTrip = Vocabularies.read(Vocabularies.write(vocab));
        Vocabularies.Reading legacy = Vocabularies.read(Map.of(
                "format", Vocabularies.FORMAT,
                "tagTypes", List.of(Map.of("name", "smoke"))));
        check(EffectiveTags.of(feature, rule, scenario).size() == 3
                && Objects.equals(TagValues.values(retryType, retryTag).get("maxAttempts"), 3)
                && roundTrip.problems().isEmpty()
                && roundTrip.vocabulary().tagType(Retry.class.getName()).equals(Optional.of(retryType))
                && roundTrip.vocabulary().tagType("retries").equals(Optional.of(retryType))
                && roundTrip.vocabulary().stepType("CartSteps#seed").equals(Optional.of(stepType))
                && roundTrip.vocabulary().parameterType("cents").equals(Optional.of(paramType))
                && legacy.problems().isEmpty()
                && legacy.vocabulary().tagType("smoke").map(TagType::id).equals(Optional.of("smoke"))
                && ValueSyntax.DEFAULT.find("url=${api.url:local} id=#{#id}").size() == 2,
                "gherkin-model");
        score++;

        // 4. pickleflow-injection-api + pickleflow-platform-api + pickleflow-processor-api
        PortableEvents events = new PortableEvents();
        boolean[] scopeClosed = {false};
        PortableObjectFactory rootObjects = new PortableObjectFactory(null, scopeClosed);
        Context rootContext = newContext("root", config, rootObjects, expressions, events);

        List<String> eventTrace = new ArrayList<>();
        rootObjects.register(List.class, eventTrace);
        List<String> execTrace = new ArrayList<>();

        ParameterConverter<Integer> centsConverter = (text, ctx) ->
                Integer.parseInt(text) * ctx.configuration().get("cents.multiplier", Integer.class).orElse(1);
        DataTableConverter<String> tableConverter = (table, ctx) -> table.rows().get(1).get(0);
        DocStringConverter<String> docConverter = (doc, ctx) -> Objects.requireNonNull(doc.contentType());
        TagConverter<Retry> tagConverter = (tag, ctx) ->
                new RetrySpec(((Number) TagValues.values(retryType, tag).getOrDefault("maxAttempts", 1)).intValue());

        Converter<String, Integer> genericCents = centsConverter;
        Converter<DataTable, String> genericTable = tableConverter;
        Converter<DocString, String> genericDoc = docConverter;
        Converter<Tag, Retry> genericTag = tagConverter;

        QueryExpression smoke = Queries.parse("@smoke");
        GherkinNode scenarioNode = new PortableNode(feature, rule, scenario, null);
        GherkinNode stepAt = new PortableNode(feature, rule, scenario, stepNode);
        StepAction seed = (ctx, at) -> {
            StepNode current = Objects.requireNonNull(at.step());
            int amount = genericCents.convert("250", ctx);
            String sku = genericTable.convert(Objects.requireNonNull(current.dataTable()), ctx);
            String lang = genericDoc.convert(Objects.requireNonNull(current.docString()), ctx);
            Retry boundRetry = genericTag.convert(retryTag, ctx);
            ctx.objects().register(String.class, amount + ":" + sku + ":" + lang + ":" + boundRetry.maxAttempts());
            execTrace.add("run:" + ctx.objects().get(String.class).orElse(""));
        };
        Hook glueHook = (ctx, at, next) -> {
            execTrace.add("glue:" + Objects.requireNonNull(at.scenario()).name());
            next.proceed(ctx);
        };
        boolean hooked = smoke.matches(ModelQueryTarget.of(feature, rule, scenario));
        CompiledFeature compiled = new CompiledFeature() {
            @Override
            public URI source() {
                return URI.create("classpath:features/storefront.feature");
            }

            @Override
            public void build(FeatureBuilder b) {
                b.glue(String.class, objects -> "glue").feature(feature.name(), feature.line(), feature.tags());
                b.group("chrome", Group.Strategy.POOL, 2).end();
                b.scenario(scenario.name(), scenario.line(), "chrome", scenario.tags());
                if (hooked) {
                    b.around(-5, glueHook);
                }
                b.step(StepKeyword.GIVEN, stepNode.text(), stepNode.line(),
                        Objects.requireNonNull(stepNode.dataTable()), seed).end();
                b.end();
            }
        };
        PortableFeatureBuilder recorded = new PortableFeatureBuilder();
        compiled.build(recorded);
        SuiteGlue suiteGlue = new SuiteGlue() {
            @Override
            public Suite wire(Suite suite, List<Feature> features) {
                return features.stream().anyMatch(f -> Queries.matches(f, smoke))
                        ? suite.around(-30, (ctx, next) -> {
                            execTrace.add("suite:" + ctx.name());
                            next.proceed(ctx);
                        })
                        : suite;
            }

            @Override
            public void subscribe(EventSource source, ObjectFactory objects) {
                source.subscribe(StepOutcome.class, 5, outcome -> {
                    @SuppressWarnings("unchecked")
                    List<String> log = objects.get(List.class).orElseThrow();
                    log.add(outcome.step() + ":" + outcome.status());
                });
                source.subscribe(SpecificationEvent.class, 10, specEvent -> {
                    @SuppressWarnings("unchecked")
                    List<String> log = objects.get(List.class).orElseThrow();
                    switch (specEvent) {
                        case SpecificationEvent.SuiteStarted su -> log.add("U+:" + su.suite());
                        case SpecificationEvent.SuiteFinished suf ->
                                log.add("U-:" + suf.status() + ":" + suf.duration().toMillis());
                        case SpecificationEvent.FeatureStarted fs -> log.add("F+:" + fs.feature().name());
                        case SpecificationEvent.FeatureFinished ff ->
                                log.add("F-:" + ff.status() + ":" + ff.duration().toMillis());
                        case SpecificationEvent.ScenarioStarted ss -> log.add("S+:" + ss.scenario().name());
                        case SpecificationEvent.ScenarioFinished sf -> log.add("S-:" + sf.status());
                        case SpecificationEvent.StepStarted st -> log.add("T+:" + st.step().text());
                        case SpecificationEvent.StepFinished stf -> log.add("T-:" + stf.status());
                    }
                });
            }
        };
        suiteGlue.subscribe(events, rootObjects);

        SuiteFactory suiteFactory = new PortableSuiteFactory();
        Hook recordedHook = Objects.requireNonNull(recorded.hook);
        StepAction recordedStep = Objects.requireNonNull(recorded.action);
        Suite scenarioSuite = suiteFactory.serial(scenario.name())
                .around(-10, (ctx, next) -> {
                    execTrace.add("scenario:" + ctx.name());
                    next.proceed(ctx);
                })
                .around(recorded.hookOrder, (ctx, next) -> recordedHook.run(ctx, scenarioNode, next))
                .aroundEach(0, (ctx, next) -> {
                    execTrace.add("step:" + ctx.name());
                    next.proceed(ctx);
                    ctx.events().publish(new StepOutcome(Instant.ofEpochMilli(1_700_000_000_000L),
                            ctx.name(), Status.PASSED));
                })
                .add(stepNode.text(), ctx -> recordedStep.run(ctx, stepAt));
        Suite poolSuite = suiteFactory.pool("chrome", 2)
                .aroundWorker(-15, (ctx, next) -> {
                    execTrace.add("worker:" + ctx.name());
                    next.proceed(ctx);
                })
                .add(scenarioSuite);
        Suite featureSuite = suiteFactory.parallel(feature.name())
                .around(-20, (ctx, next) -> {
                    execTrace.add("feature:" + ctx.name());
                    next.proceed(ctx);
                })
                .add(poolSuite);
        Suite rootSuite = suiteGlue.wire(suiteFactory.serial("CheckoutSuite"), List.of(feature)).add(featureSuite);

        Instant now = Instant.ofEpochMilli(1_700_000_000_000L);
        events.publish(new SpecificationEvent.SuiteStarted(now, "CheckoutSuite", List.of(feature)));
        events.publish(new SpecificationEvent.FeatureStarted(now, feature));
        events.publish(new SpecificationEvent.ScenarioStarted(now, feature, rule, scenario));
        events.publish(new SpecificationEvent.StepStarted(now, feature, rule, scenario, stepNode));
        Status passed = rootSuite.run(rootContext);
        events.publish(new SpecificationEvent.StepFinished(now, feature, rule, scenario, stepNode,
                passed, Duration.ofMillis(5), null));
        events.publish(new SpecificationEvent.ScenarioFinished(now, feature, rule, scenario,
                passed, Duration.ofMillis(10), null));
        events.publish(new SpecificationEvent.FeatureFinished(now, feature,
                passed, Duration.ofMillis(15), null));
        events.publish(new SpecificationEvent.SuiteFinished(now, "CheckoutSuite", List.of(feature),
                passed, Duration.ofMillis(20), null));

        boolean[] leafScopeClosed = {false};
        Status leafPassed = suiteFactory.serial("leaf-check")
                .add("leaf-check", ctx -> execTrace.add("leaf:" + ctx.name()))
                .run(newContext("root", config, new PortableObjectFactory(null, leafScopeClosed), expressions, events));

        boolean[] skippedScopeClosed = {false};
        Status skipped = suiteFactory.serial("Guarded")
                .around(0, (ctx, next) -> {
                    // intentionally short-circuit without calling next
                })
                .add("Never runs", ctx -> execTrace.add("should-not-run"))
                .run(newContext("root", config, new PortableObjectFactory(null, skippedScopeClosed), expressions, events));

        boolean[] failedScopeClosed = {false};
        Status failed = suiteFactory.serial("Boom")
                .add("Explode", ctx -> {
                    throw new AssertionError("boom");
                })
                .run(newContext("root", config, new PortableObjectFactory(null, failedScopeClosed), expressions, events));

        check(passed == Status.PASSED
                && scopeClosed[0]
                && leafPassed == Status.PASSED
                && leafScopeClosed[0]
                && skipped == Status.SKIPPED
                && skippedScopeClosed[0]
                && failed == Status.FAILED
                && failedScopeClosed[0]
                && rootObjects.get(String.class).isEmpty()
                && compiled.source().toString().equals("classpath:features/storefront.feature")
                && recorded.calls.equals(List.of("glue:java.lang.String", "feature:Storefront",
                        "group:chrome:POOL:2", "end", "scenario:Checkout order:chrome", "around:-5",
                        "step:GIVEN:a cart worth 250", "end", "end"))
                && eventTrace.equals(List.of(
                        "U+:CheckoutSuite",
                        "F+:Storefront",
                        "S+:Checkout order",
                        "T+:a cart worth 250",
                        "a cart worth 250:PASSED",
                        "T-:PASSED",
                        "S-:PASSED",
                        "F-:PASSED:15",
                        "U-:PASSED:20"))
                && execTrace.equals(List.of(
                        "suite:CheckoutSuite",
                        "feature:Storefront",
                        "worker:chrome#1",
                        "scenario:Checkout order",
                        "glue:Checkout order",
                        "step:a cart worth 250",
                        "run:25000:BOOK-1:json:3",
                        "leaf:leaf-check")),
                "platform-api & processor-api");
        score++;

        // 5. pickleflow-gherkin & pickleflow-gherkin-syntax (parse, expand, query, edit, pluggable interpolation)
        ExpressionEngine pluggableEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                Object result;
                if ("total".equals(expression.trim())) {
                    result = context.variable("price").map(v -> ((Number) v).intValue() * 2).orElse(0);
                } else {
                    result = context.variable(expression.trim()).orElse(null);
                }
                return Optional.ofNullable(result).map(clazz::cast);
            }
        };
        Gherkin gherkin = DefaultGherkin.builder()
                .expressions(pluggableEngine)
                .build();
        String gherkinSource = """
                @smoke
                Feature: Checkout
                  Scenario Outline: Buy items
                    Given a "${env:staging}" cart worth #{total} for <sku>
                    Examples:
                      | sku    |
                      | BOOK-1 |
                """;
        GherkinLanguage lang = GherkinLanguage.builder().build();
        SyntaxTree syntaxTree = lang.parse(gherkinSource);
        List<Diagnostic> gherkinDiagnostics = lang.diagnostics(syntaxTree);
        List<Feature> parsedFeatures = gherkin.parse(gherkinSource, null);
        Feature expandedFeature = gherkin.expand(parsedFeatures.get(0));
        Interpolator gherkinInterpolator = gherkin.interpolator();
        Feature resolvedFeature = gherkinInterpolator.resolve(expandedFeature, exprContext(
                Map.of("env", "prod", "price", 150), Map.of(), true));
        List<Scenario> matchedScenarios = gherkin.scenarios(List.of(resolvedFeature), "@smoke");
        GherkinDocument editedDoc = GherkinDocument.parse(gherkinSource, gherkin)
                .editFeature(0, f -> f.rename("Fast Checkout"));
        check(gherkinDiagnostics.isEmpty()
                && matchedScenarios.size() == 1
                && matchedScenarios.get(0).steps().get(0).text().equals("a \"prod\" cart worth 300 for BOOK-1")
                && !editedDoc.edits().isEmpty()
                && editedDoc.text().contains("Feature: Fast Checkout"),
                "gherkin & gherkin-syntax");
        score++;

        System.out.println("The portable core ran: " + score);
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new IllegalStateException("Portable core check failed: " + what);
        }
    }

    private static ExpressionContext exprContext(Map<String, Object> vars, Map<String, Object> beans,
                                                 boolean restricted) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.ofNullable(beans.get(name));
            }

            @Override
            public boolean restricted() {
                return restricted;
            }
        };
    }

    private static Context newContext(String name, Configuration config, ObjectFactory objects,
                                      ExpressionEngine expressions, EventPublisher events) {
        return new Context() {
            @Override
            public String name() {
                return name;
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
                return expressions;
            }

            @Override
            public EventPublisher events() {
                return events;
            }
        };
    }

    private static final class PortableConfig implements Configuration {

        private final Map<String, Object> entries;

        private PortableConfig(Map<String, Object> entries) {
            this.entries = entries;
        }

        @Override
        public <T> Optional<T> get(String key, Class<T> clazz) {
            return Optional.ofNullable(entries.get(key)).map(clazz::cast);
        }

        @Override
        public <T> List<T> getList(String key, Class<T> elementType) {
            Object value = entries.get(key);
            if (!(value instanceof List<?> raw)) {
                return List.of();
            }
            List<T> typed = new ArrayList<>(raw.size());
            for (Object item : raw) {
                typed.add(elementType.cast(item));
            }
            return List.copyOf(typed);
        }
    }

    private static final class PortableObjectFactory implements ObjectFactory {

        private final @Nullable PortableObjectFactory parent;
        private final boolean[] closedFlag;
        private final Map<Class<?>, Object> byType = new HashMap<>();

        private PortableObjectFactory(@Nullable PortableObjectFactory parent, boolean[] closedFlag) {
            this.parent = parent;
            this.closedFlag = closedFlag;
        }

        @Override
        public <T> Optional<T> get(Class<T> type) {
            Object value = byType.get(type);
            if (value != null) {
                return Optional.of(type.cast(value));
            }
            return parent != null ? parent.get(type) : Optional.empty();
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
        public <T> void registerFactory(Class<T> type, Function<? super ObjectFactory, ? extends T> factory) {
            register(type, factory.apply(this));
        }

        @Override
        public ObjectFactory openScope() {
            return new PortableObjectFactory(this, closedFlag);
        }

        @Override
        public void close() {
            closedFlag[0] = true;
        }
    }

    /** Where a portable step or hook runs. */
    private record PortableNode(Feature feature, @Nullable Rule rule, @Nullable Scenario scenario,
            @Nullable StepNode step) implements GherkinNode {}

    /** Records what a compiled feature describes, keeping its first hook and step. */
    private static final class PortableFeatureBuilder implements FeatureBuilder {
        final List<String> calls = new ArrayList<>();
        @Nullable Hook hook;
        int hookOrder;
        @Nullable StepAction action;

        @Override
        public <T> FeatureBuilder glue(Class<T> type, Function<? super ObjectFactory, ? extends T> factory) {
            calls.add("glue:" + type.getName());
            return this;
        }

        @Override
        public FeatureBuilder glue(Class<?> type) {
            calls.add("glue:" + type.getName());
            return this;
        }

        @Override
        public FeatureBuilder feature(String name, int line, List<Tag> tags) {
            calls.add("feature:" + name);
            return this;
        }

        @Override
        public FeatureBuilder rule(String name, int line, List<Tag> tags) {
            calls.add("rule:" + name);
            return this;
        }

        @Override
        public FeatureBuilder outline(String name, int line, List<Tag> tags) {
            calls.add("outline:" + name);
            return this;
        }

        @Override
        public FeatureBuilder group(String name, Group.Strategy strategy, int concurrency) {
            calls.add("group:" + name + ":" + strategy.name() + ":" + concurrency);
            return this;
        }

        @Override
        public FeatureBuilder scenario(String name, int line, @Nullable String group, List<Tag> tags) {
            calls.add("scenario:" + name + ":" + group);
            return this;
        }

        @Override
        public FeatureBuilder step(StepKeyword keyword, String text, int line, StepAction stepAction) {
            return record(keyword, text, stepAction);
        }

        @Override
        public FeatureBuilder step(StepKeyword keyword, String text, int line, DataTable table,
                StepAction stepAction) {
            return record(keyword, text, stepAction);
        }

        @Override
        public FeatureBuilder step(StepKeyword keyword, String text, int line, DocString docString,
                StepAction stepAction) {
            return record(keyword, text, stepAction);
        }

        private FeatureBuilder record(StepKeyword keyword, String text, StepAction stepAction) {
            calls.add("step:" + keyword.name() + ":" + text);
            if (action == null) {
                action = stepAction;
            }
            return this;
        }

        @Override
        public FeatureBuilder around(int order, Hook around) {
            calls.add("around:" + order);
            if (hook == null) {
                hook = around;
                hookOrder = order;
            }
            return this;
        }

        @Override
        public FeatureBuilder aroundWorker(int order, Hook around) {
            calls.add("aroundWorker:" + order);
            return this;
        }

        @Override
        public FeatureBuilder aroundEach(int order, Hook around) {
            calls.add("aroundEach:" + order);
            return this;
        }

        @Override
        public FeatureBuilder end() {
            calls.add("end");
            return this;
        }
    }

    private static final class PortableEvents implements EventPublisher, EventSource {

        private record Subscription<T extends Event>(Class<T> type, int order, long seq, Consumer<T> listener) {
            void notifyIfMatches(Event event) {
                if (type.isInstance(event)) {
                    listener.accept(type.cast(event));
                }
            }
        }

        private final List<Subscription<?>> subscriptions = new ArrayList<>();
        private long nextSeq;

        @Override
        public void publish(Event event) {
            List<Subscription<?>> snapshot = new ArrayList<>(subscriptions);
            snapshot.sort(Comparator.<Subscription<?>>comparingInt(Subscription::order)
                    .thenComparingLong(Subscription::seq));
            for (Subscription<?> sub : snapshot) {
                sub.notifyIfMatches(event);
            }
        }

        @Override
        public <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
            subscriptions.add(new Subscription<>(type, order, nextSeq++, listener));
        }
    }

    private static final class PortableSuiteFactory implements SuiteFactory {

        @Override
        public Suite serial(String name) {
            return new PortableSuite(name);
        }

        @Override
        public Suite parallel(String name) {
            // Single-threaded portable runtime executes parallel suites sequentially.
            return new PortableSuite(name);
        }

        @Override
        public Suite pool(String name, int maxConcurrency) {
            if (maxConcurrency <= 0) {
                throw new IllegalArgumentException("maxConcurrency must be positive: " + maxConcurrency);
            }
            // Single-threaded portable runtime executes pooled suites with one worker lane.
            return new PortableSuite(name);
        }
    }

    private static final class PortableSuite implements Suite {

        private record OrderedMiddleware(int order, long seq, Middleware middleware) {}

        private record Entry(String name, Invocation invocation) {}

        private final String name;
        private final List<OrderedMiddleware> suiteMiddlewares;
        private final List<OrderedMiddleware> workerMiddlewares;
        private final List<OrderedMiddleware> childMiddlewares;
        private final List<Entry> entries;

        private PortableSuite(String name) {
            this(name, List.of(), List.of(), List.of(), List.of());
        }

        private PortableSuite(String name, List<OrderedMiddleware> suiteMiddlewares,
                              List<OrderedMiddleware> workerMiddlewares, List<OrderedMiddleware> childMiddlewares,
                              List<Entry> entries) {
            this.name = name;
            this.suiteMiddlewares = suiteMiddlewares.isEmpty() ? List.of() : List.copyOf(suiteMiddlewares);
            this.workerMiddlewares = workerMiddlewares.isEmpty() ? List.of() : List.copyOf(workerMiddlewares);
            this.childMiddlewares = childMiddlewares.isEmpty() ? List.of() : List.copyOf(childMiddlewares);
            this.entries = entries.isEmpty() ? List.of() : List.copyOf(entries);
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Suite around(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(suiteMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new PortableSuite(name, next, workerMiddlewares, childMiddlewares, entries);
        }

        @Override
        public Suite aroundWorker(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(workerMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new PortableSuite(name, suiteMiddlewares, next, childMiddlewares, entries);
        }

        @Override
        public Suite aroundEach(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(childMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new PortableSuite(name, suiteMiddlewares, workerMiddlewares, next, entries);
        }

        @Override
        public Suite add(Node child) {
            List<Entry> next = new ArrayList<>(entries);
            next.add(new Entry(child.name(), child));
            return new PortableSuite(name, suiteMiddlewares, workerMiddlewares, childMiddlewares, next);
        }

        @Override
        public Suite add(String actionName, Invocation invocation) {
            List<Entry> next = new ArrayList<>(entries);
            next.add(new Entry(actionName, invocation));
            return new PortableSuite(name, suiteMiddlewares, workerMiddlewares, childMiddlewares, next);
        }

        @Override
        public void proceed(Context context) throws Throwable {
            Context suiteContext = newContext(name, context.configuration(), context.objects(),
                    context.expressions(), context.events());
            Invocation body = this::runWithWorker;
            chain(suiteMiddlewares, body).proceed(suiteContext);
        }

        @Override
        public Status run(Context context) {
            boolean[] proceeded = {false};
            Invocation body = ctx -> {
                proceeded[0] = true;
                runWithWorker(ctx);
            };
            try (ObjectFactory scope = context.objects().openScope()) {
                Context suiteContext = newContext(name, context.configuration(), scope,
                        context.expressions(), context.events());
                chain(suiteMiddlewares, body).proceed(suiteContext);
                return proceeded[0] ? Status.PASSED : Status.SKIPPED;
            } catch (Throwable failure) {
                return Status.FAILED;
            }
        }

        private void runWithWorker(Context context) throws Throwable {
            if (workerMiddlewares.isEmpty()) {
                runEntries(context);
                return;
            }
            try (ObjectFactory workerScope = context.objects().openScope()) {
                Context workerContext = newContext(name + "#1", context.configuration(), workerScope,
                        context.expressions(), context.events());
                chain(workerMiddlewares, this::runEntries).proceed(workerContext);
            }
        }

        private void runEntries(Context context) throws Throwable {
            for (Entry entry : entries) {
                Context childContext = newContext(entry.name(), context.configuration(), context.objects(),
                        context.expressions(), context.events());
                chain(childMiddlewares, entry.invocation()).proceed(childContext);
            }
        }

        private static Invocation chain(List<OrderedMiddleware> middlewares, Invocation terminal) {
            List<OrderedMiddleware> sorted = new ArrayList<>(middlewares);
            sorted.sort(Comparator.<OrderedMiddleware>comparingInt(OrderedMiddleware::order)
                    .thenComparingLong(OrderedMiddleware::seq));
            Invocation current = terminal;
            for (int i = sorted.size() - 1; i >= 0; i--) {
                Middleware mw = sorted.get(i).middleware();
                Invocation next = current;
                current = ctx -> mw.execute(ctx, next);
            }
            return current;
        }
    }
}
