package io.pickleflow.gherkin.wasm.it;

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
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.Queries;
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
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Concurrency;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Engine;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Finished;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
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

        // 4. pickleflow-injection-api + pickleflow-platform-api
        List<String> trace = new ArrayList<>();
        List<String> events = new ArrayList<>();
        DataTable cartTable = Objects.requireNonNull(stepNode.dataTable());
        DocString cartPayload = Objects.requireNonNull(stepNode.docString());
        PortableContainer objects = new PortableContainer(Map.of(CartGlue.class, "scenario"));
        objects.know(CartGlue.class, lifetime -> new CartGlue(lifetime.getInstance(Configuration.class)));
        objects.addClass(CartGlue.class);
        objects.addInstance(Configuration.class, config);

        Retry retryLiteral = new RetrySpec(3);
        Middleware retryPolicy = execution -> {
            for (int attempt = 1; ; attempt++) {
                try {
                    execution.proceed();
                    return;
                } catch (AssertionError failure) {
                    if (attempt >= retryLiteral.maxAttempts()) {
                        throw failure;
                    }
                }
            }
        };
        boolean hooked = Queries.parse("@smoke").matches(ModelQueryTarget.of(feature, rule, scenario));
        Middleware glueAround = execution -> {
            trace.add("around:" + execution.node().descriptor().name() + "#" + execution.attempt());
            execution.proceed();
        };
        URI checkoutUri = URI.create("classpath:features/checkout.feature");
        Leaf cartStep = new Leaf(descriptor("checkout:5", Descriptor.Kind.STEP, stepNode.text(), "step", checkoutUri),
                List.of(), List.of(), List.of(), lifetime -> {
                    CartGlue glue = lifetime.getInstance(CartGlue.class);
                    String sku = cartTable.rows().get(1).get(0);
                    String lang = Objects.requireNonNull(cartPayload.contentType());
                    trace.add("step:" + glue.seed(250) + ":" + sku + ":" + lang + ":glue" + glue.id);
                });
        Container scenarioNode = new Container(
                descriptor("checkout:4", Descriptor.Kind.SCENARIO, scenario.name(), "scenario", checkoutUri),
                new Concurrency(Concurrency.Mode.SERIAL, 1), OnChildFailure.STOP,
                List.of(retryPolicy), hooked ? List.of(glueAround) : List.of(),
                List.of(new Lock("cart-db", Lock.Access.WRITE), new Permit("chrome", 2)),
                List.of(cartStep));
        Container featureNode = new Container(
                descriptor("checkout:2", Descriptor.Kind.FEATURE, feature.name(), "feature", checkoutUri),
                new Concurrency(Concurrency.Mode.PARALLEL, 2), OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(scenarioNode));
        Container runNode = new Container(
                descriptor("run", Descriptor.Kind.RUN, "CheckoutSuite", "run", null),
                new Concurrency(Concurrency.Mode.SERIAL, 1), OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(featureNode));
        EventListener listener = event -> {
            if (event instanceof Started started) {
                events.add(started.node().descriptor().kind() + "#" + started.attempt() + ":started");
            } else if (event instanceof Finished finished) {
                events.add(finished.node().descriptor().kind() + "#" + finished.attempt() + ":"
                        + finished.result().status());
            }
        };
        Engine engine = new PortableEngine();
        Result passed = engine.run(runNode, objects, listener);

        Leaf explode = new Leaf(descriptor("boom:2", Descriptor.Kind.STEP, "Explode", "step", null),
                List.of(), List.of(), List.of(), lifetime -> {
                    throw new AssertionError("boom");
                });
        Leaf never = new Leaf(descriptor("boom:3", Descriptor.Kind.STEP, "Never runs", "step", null),
                List.of(), List.of(), List.of(), lifetime -> trace.add("should-not-run"));
        Result failed = engine.run(new Container(descriptor("boom", Descriptor.Kind.SCENARIO, "Boom", "scenario", null),
                new Concurrency(Concurrency.Mode.SERIAL, 1), OnChildFailure.STOP, List.of(), List.of(), List.of(),
                List.of(explode, never)), objects, event -> { });
        Leaf pending = new Leaf(descriptor("todo:2", Descriptor.Kind.STEP, "Not yet", "step", null),
                List.of(), List.of(), List.of(), lifetime -> {
                    throw new PendingException();
                });
        Result pendingResult = engine.run(new Container(descriptor("todo", Descriptor.Kind.SCENARIO, "Todo", "scenario",
                null), new Concurrency(Concurrency.Mode.SERIAL, 1), OnChildFailure.STOP, List.of(), List.of(), List.of(),
                List.of(pending, never)), objects, event -> { });
        Result skipped = engine.run(new Container(
                descriptor("guarded", Descriptor.Kind.SCENARIO, "Guarded", "scenario", null),
                new Concurrency(Concurrency.Mode.SERIAL, 1), OnChildFailure.STOP, List.of(),
                List.of(execution -> trace.add("guard")), List.of(), List.of(never)), objects, event -> { });

        check(passed.status() == Status.PASSED
                && failed.status() == Status.FAILED
                && pendingResult.status() == Status.PENDING
                && skipped.status() == Status.SKIPPED
                && objects.closed == objects.opened
                && trace.equals(List.of(
                        "around:" + scenario.name() + "#1",
                        "around:" + scenario.name() + "#2",
                        "step:25000:BOOK-1:json:glue2",
                        "guard"))
                && events.equals(List.of(
                        "RUN#1:started", "FEATURE#1:started",
                        "SCENARIO#1:started", "STEP#1:started", "STEP#1:FAILED", "SCENARIO#1:FAILED",
                        "SCENARIO#2:started", "STEP#1:started", "STEP#1:PASSED", "SCENARIO#2:PASSED",
                        "FEATURE#1:PASSED", "RUN#1:PASSED")),
                "injection-api & platform-api");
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

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name, String scope,
                                         @Nullable URI uri) {
        return new Descriptor(id, kind, name, scope, uri, Location.UNKNOWN, List.of());
    }

    /** Glue living in the "scenario" scope: each lifetime gets its own, numbered in creation order. */
    private static final class CartGlue {
        private static int created;
        private final Configuration config;
        private final int id = ++created;

        private CartGlue(Configuration config) {
            this.config = config;
        }

        int seed(int amount) {
            if (id == 1) {
                throw new AssertionError("flaky first attempt");
            }
            return amount * config.get("cents.multiplier", Integer.class).orElse(1);
        }
    }

    /** What a single-threaded framework does without reflection: it constructs the classes it knows factories for. */
    private static final class PortableContainer implements ObjectContainer {

        private final Map<Class<?>, String> scopeOf;
        private final Map<Class<?>, Function<Lifetime, Object>> factories = new HashMap<>();
        private final Map<Class<?>, Function<Lifetime, Object>> classes = new HashMap<>();
        private final Map<Class<?>, Object> instances = new HashMap<>();
        private int opened;
        private int closed;

        private PortableContainer(Map<Class<?>, String> scopeOf) {
            this.scopeOf = scopeOf;
        }

        void know(Class<?> type, Function<Lifetime, Object> factory) {
            factories.put(type, factory);
        }

        @Override
        public void addClass(Class<?> glueClass) {
            Function<Lifetime, Object> factory = factories.get(glueClass);
            if (factory == null) {
                throw new IllegalArgumentException("cannot construct " + glueClass.getName());
            }
            classes.put(glueClass, factory);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public Lifetime open(String scope) {
            return new PortableLifetime(this, null, scope);
        }
    }

    private static final class PortableLifetime implements Lifetime {

        private final PortableContainer container;
        private final @Nullable PortableLifetime parent;
        private final String scope;
        private final Map<Class<?>, Object> objects = new HashMap<>();
        private boolean closed;

        private PortableLifetime(PortableContainer container, @Nullable PortableLifetime parent, String scope) {
            this.container = container;
            this.parent = parent;
            this.scope = scope;
            container.opened++;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            for (PortableLifetime lifetime = this; lifetime != null; lifetime = lifetime.parent) {
                Object held = lifetime.objects.get(type);
                if (held != null) {
                    return type.cast(held);
                }
            }
            Object shared = container.instances.get(type);
            if (shared != null) {
                return type.cast(shared);
            }
            Function<Lifetime, Object> factory = container.classes.get(type);
            if (factory == null) {
                throw new NoSuchElementException("no " + type.getName());
            }
            PortableLifetime home = this;
            for (PortableLifetime lifetime = this; lifetime != null; lifetime = lifetime.parent) {
                if (lifetime.scope.equals(container.scopeOf.get(type))) {
                    home = lifetime;
                }
            }
            Object created = factory.apply(home);
            home.objects.put(type, created);
            return type.cast(created);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            objects.put(type, instance);
        }

        @Override
        public Lifetime open(String scope) {
            return new PortableLifetime(container, this, scope);
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                container.closed++;
            }
        }
    }

    /**
     * A single-threaded engine: constraints are trivially held and parallel children run one after another, but
     * policies, lifetimes, arounds, failure handling and events follow the platform-api contract.
     */
    private static final class PortableEngine implements Engine {

        @Override
        public Result run(Node root, ObjectContainer objects, EventListener listener) {
            String scope = root.descriptor().scope();
            if (scope == null || !root.policies().isEmpty()) {
                throw new IllegalArgumentException("the root needs a scope and no policies");
            }
            try (Lifetime lifetime = objects.open(scope)) {
                return attempts(root, lifetime, true, listener);
            }
        }

        private Result attempts(Node node, Lifetime parent, boolean opened, EventListener listener) {
            int[] attempt = {0};
            Status[] last = {Status.SKIPPED};
            Throwable[] failure = {null};
            Invocation body = () -> {
                attempt[0]++;
                listener.on(new Started(node, attempt[0]));
                String scope = node.descriptor().scope();
                boolean opens = !opened && scope != null;
                Lifetime lifetime = !opened && scope != null ? parent.open(scope) : parent;
                boolean[] proceeded = {false};
                try {
                    chain(node.arounds(), node, lifetime, attempt, () -> {
                        proceeded[0] = true;
                        children(node, lifetime, listener);
                    }).invoke();
                    last[0] = proceeded[0] ? Status.PASSED : Status.SKIPPED;
                    listener.on(new Finished(node, attempt[0], new Result(last[0], null, Duration.ZERO)));
                } catch (Throwable thrown) {
                    last[0] = thrown instanceof PendingException ? Status.PENDING : Status.FAILED;
                    listener.on(new Finished(node, attempt[0], new Result(last[0], thrown, Duration.ZERO)));
                    throw thrown;
                } finally {
                    if (opens) {
                        lifetime.close();
                    }
                }
            };
            try {
                chain(node.policies(), node, parent, attempt, body).invoke();
            } catch (Throwable thrown) {
                failure[0] = thrown;
            }
            if (attempt[0] == 0) {
                return new Result(Status.SKIPPED, null, Duration.ZERO);
            }
            Status status = failure[0] == null ? last[0]
                    : failure[0] instanceof PendingException ? Status.PENDING : Status.FAILED;
            return new Result(status, failure[0], Duration.ZERO);
        }

        private void children(Node node, Lifetime lifetime, EventListener listener) throws Throwable {
            if (node instanceof Leaf leaf) {
                leaf.action().run(lifetime);
                return;
            }
            Container container = (Container) node;
            Throwable stopped = null;
            for (Node child : container.children()) {
                if (stopped != null) {
                    listener.on(new Finished(child, 1, new Result(Status.SKIPPED, null, Duration.ZERO)));
                    continue;
                }
                Result result = attempts(child, lifetime, false, listener);
                if (result.failure() != null && container.onChildFailure() == OnChildFailure.STOP) {
                    stopped = Objects.requireNonNull(result.failure());
                }
            }
            if (stopped != null) {
                throw stopped;
            }
        }

        private static Invocation chain(List<Middleware> middlewares, Node node, Lifetime lifetime, int[] attempt,
                                        Invocation terminal) {
            Invocation current = terminal;
            for (int i = middlewares.size() - 1; i >= 0; i--) {
                Middleware middleware = middlewares.get(i);
                Invocation next = current;
                current = () -> middleware.execute(new Execution() {
                    @Override
                    public Node node() {
                        return node;
                    }

                    @Override
                    public Lifetime lifetime() {
                        return lifetime;
                    }

                    @Override
                    public int attempt() {
                        return Math.max(1, attempt[0]);
                    }

                    @Override
                    public void proceed() throws Throwable {
                        next.invoke();
                    }
                });
            }
            return current;
        }

        @FunctionalInterface
        private interface Invocation {
            void invoke() throws Throwable;
        }
    }
}
