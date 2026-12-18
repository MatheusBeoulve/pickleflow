package io.pickleflow.runtime;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterpolatingResolversTest {

    /** The project's configuration. */
    private static final ExpressionContext CONFIGURATION = context(Map.of("env.target", "staging", "retries", 3));

    private final InterpolatingResolvers resolvers = new InterpolatingResolvers(
            DefaultInterpolator.of(ValueSyntax.DEFAULT, new VariableEngine()), CONFIGURATION);

    @Test
    void placeholdersReadTheBaseContextWithTheirDefaults() {
        Resolver resolver = resolvers.resolver(List.of(node("checkout", Descriptor.Kind.FEATURE, "Checkout")));

        assertThat(resolver.text("Pays on ${env.target:local}")).isEqualTo("Pays on staging");
        assertThat(resolver.text("Gateway ${gateway.url:https://sandbox}")).isEqualTo("Gateway https://sandbox");
        assertThat(resolver.text("Unknown ${nothing}")).as("no value and no default: left as written")
                .isEqualTo("Unknown ${nothing}");
    }

    @Test
    void theElementsANodeIsInAreVariablesWithTheirResolvedNames() {
        Node feature = node("checkout", Descriptor.Kind.FEATURE, "Checkout");
        Node rule = node("refunds", Descriptor.Kind.RULE, "Refunds");
        Node scenario = node("refund", Descriptor.Kind.SCENARIO, "Refund on ${env.target}");
        Node step = node("step", Descriptor.Kind.STEP, "Given a refund");

        Resolver resolver = resolvers.resolver(List.of(feature, rule, scenario, step));

        assertThat(resolver.text("${scenario.name} / ${rule.name} / ${feature.name} / ${scenario.id}"))
                .isEqualTo("Refund on staging / Refunds / Checkout / refund");
        assertThat(resolver.text("#{#scenario.name} in #{#feature.name}")).isEqualTo("Refund on staging in Checkout");
    }

    @Test
    void aNameSeesOnlyTheElementsAroundIt() {
        Node feature = node("checkout", Descriptor.Kind.FEATURE, "Checkout ${feature.name:unnamed}");
        Node rule = node("refunds", Descriptor.Kind.RULE, "${feature.name} rule ${rule.name:unnamed}");
        Node scenario = node("refund", Descriptor.Kind.SCENARIO, "${rule.name}: ${scenario.name:unnamed}");

        Resolver resolver = resolvers.resolver(List.of(feature, rule, scenario));

        assertThat(resolver.text("${feature.name}")).isEqualTo("Checkout unnamed");
        assertThat(resolver.text("${rule.name}")).isEqualTo("Checkout unnamed rule unnamed");
        assertThat(resolver.text("${scenario.name}")).isEqualTo("Checkout unnamed rule unnamed: unnamed");
    }

    @Test
    void outlinesAndExamplesBindNothingAndARuleIsOptional() {
        Node feature = node("checkout", Descriptor.Kind.FEATURE, "Checkout");
        Node outline = node("outline", Descriptor.Kind.OUTLINE, "Discount for <kind>");
        Node examples = node("examples", Descriptor.Kind.EXAMPLES, "Members");
        Node row = node("row", Descriptor.Kind.SCENARIO, "Discount for member");

        Resolver resolver = resolvers.resolver(List.of(feature, outline, examples, row));

        assertThat(resolver.text("${scenario.name} ${rule.name:no rule}")).isEqualTo("Discount for member no rule");
    }

    @Test
    void theElementsHideTheBaseContextsVariablesOfTheSameName() {
        InterpolatingResolvers shadowed = new InterpolatingResolvers(
                DefaultInterpolator.of(ValueSyntax.DEFAULT, new VariableEngine()),
                context(Map.of("feature", Map.of("name", "configured"))));

        assertThat(shadowed.resolver(List.of(node("f", Descriptor.Kind.FEATURE, "Real"))).text("${feature.name}"))
                .isEqualTo("Real");
    }

    @Test
    void aLoneValueKeepsItsTypeAndMixedTextIsText() {
        Resolver resolver = resolvers.resolver(List.of(node("checkout", Descriptor.Kind.FEATURE, "Checkout")));

        assertThat(resolver.value("${retries}")).isEqualTo(3);
        assertThat(resolver.value("#{#retries}")).isEqualTo(3);
        assertThat(resolver.value("${retries} retries")).isEqualTo("3 retries");
        assertThat(resolver.value("plain")).isEqualTo("plain");
    }

    @Test
    void aNameThatDoesNotResolveFailsMakingTheResolver() {
        Node feature = node("checkout", Descriptor.Kind.FEATURE, "Checkout #{#unknown}");

        assertThatThrownBy(() -> resolvers.resolver(List.of(feature))).isInstanceOf(ExpressionException.class);
    }

    @Test
    void aRunScopedResolverResolvesDescendantNamesByTheirPath() {
        Container scenario = new Container(descriptor("pay", Descriptor.Kind.SCENARIO, "Pay in #{#feature.name}",
                "scenario"), 1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());
        Container feature = new Container(descriptor("checkout", Descriptor.Kind.FEATURE,
                "Checkout for ${env.target}", "feature"), 1, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(scenario));
        Container run = new Container(descriptor("run", Descriptor.Kind.RUN, "Run", null), 1,
                OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));
        Resolver runResolver = resolvers.resolver(List.of(run));

        assertThat(runResolver.nameOf(feature)).isEqualTo("Checkout for staging");
        assertThat(runResolver.nameOf(scenario)).isEqualTo("Pay in Checkout for staging");
    }

    @Test
    void theEngineGivesEachLifetimeTheResolverOfItsNode() {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Leaf step = new Leaf(descriptor("step", Descriptor.Kind.STEP, "Given a cart", null), List.of(), List.of(),
                List.of(), lifetime -> seen.add(lifetime.getInstance(Resolver.class).text("${scenario.name}")));
        Container scenario = new Container(descriptor("pay", Descriptor.Kind.SCENARIO, "Pays on ${env.target}",
                "scenario"), 1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step));
        Container feature = new Container(descriptor("checkout", Descriptor.Kind.FEATURE, "Checkout", "feature"), 1,
                OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));

        Result result = new DefaultEngine(resolvers, 1, Clock.systemUTC())
                .run(feature, TestLifetime.root(), event -> { });

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(seen).containsExactly("Pays on staging");
    }

    @Test
    void ancestorNamesAreEvaluatedOncePerAncestorLifetimeNotPerDescendant() {
        AtomicInteger evaluations = new AtomicInteger();
        ExpressionEngine countingEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                Object value = expression.strip().equals("#next") ? "run-" + evaluations.incrementAndGet() : "";
                return Optional.of(clazz.cast(value));
            }
        };
        InterpolatingResolvers countingResolvers = new InterpolatingResolvers(
                DefaultInterpolator.of(ValueSyntax.DEFAULT, countingEngine), context(Map.of()));
        List<String> seen = Collections.synchronizedList(new ArrayList<>());

        Leaf step1 = new Leaf(descriptor("step-1", Descriptor.Kind.STEP, "Given step 1", null), List.of(),
                List.of(), List.of(),
                lifetime -> seen.add(lifetime.getInstance(Resolver.class).text("${feature.name}")));
        Leaf step2 = new Leaf(descriptor("step-2", Descriptor.Kind.STEP, "Given step 2", null), List.of(),
                List.of(), List.of(),
                lifetime -> seen.add(lifetime.getInstance(Resolver.class).text("${feature.name}")));
        Container s1 = new Container(descriptor("s1", Descriptor.Kind.SCENARIO, "First", "scenario"), 1,
                OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step1));
        Container s2 = new Container(descriptor("s2", Descriptor.Kind.SCENARIO, "Second", "scenario"), 1,
                OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step2));
        Container feature = new Container(descriptor("f", Descriptor.Kind.FEATURE, "Feature #{#next}", "feature"), 1,
                OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(s1, s2));

        Result result = new DefaultEngine(countingResolvers, 1, Clock.systemUTC())
                .run(feature, TestLifetime.root(), event -> { });

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(evaluations.get()).isEqualTo(1);
        assertThat(seen).containsExactly("Feature run-1", "Feature run-1");
    }

    @Test
    void bindsFeatureRuleAndScenarioTagsInExpressions() {
        Tag featureTag = Tag.of("payments");
        Tag scenarioTag = Tag.of("Timeout", 30);
        Tag issue1 = Tag.of("Issue", "JIRA-1");
        Tag issue2 = Tag.of("Issue", "JIRA-2");
        Tag dynamicTag = Tag.of("Env", "${env.target}");
        Node feature = new Leaf(new Descriptor("f1", Descriptor.Kind.FEATURE, "Checkout", null, null,
                Location.UNKNOWN, List.of(featureTag)), List.of(), List.of(), List.of(), l -> { });
        Node scenario = new Leaf(new Descriptor("s1", Descriptor.Kind.SCENARIO, "Pay", null, null,
                Location.UNKNOWN, List.of(featureTag, scenarioTag, issue1, issue2, dynamicTag)),
                List.of(), List.of(), List.of(), l -> { });

        Resolver resolver = resolvers.resolver(List.of(feature, scenario));

        assertThat(resolver.value("${scenario.tags}")).isEqualTo(Map.of(
                "payments", Map.of(),
                "Timeout", Map.of("value", 30),
                "Issue", Map.of("value", "JIRA-2"),
                "Env", Map.of("value", "staging")));
        assertThat(resolver.value("${scenario.tags.timeout.value}")).isEqualTo(30);
        assertThat(resolver.value("${scenario.tags.Timeout.value}")).isEqualTo(30);
        assertThat(resolver.value("${scenario.tags.env.value}")).isEqualTo("staging");
        assertThat(resolver.value("${scenario.allTags}")).isEqualTo(List.of(
                Map.of("name", "payments", "attributes", Map.of()),
                Map.of("name", "Timeout", "attributes", Map.of("value", 30)),
                Map.of("name", "Issue", "attributes", Map.of("value", "JIRA-1")),
                Map.of("name", "Issue", "attributes", Map.of("value", "JIRA-2")),
                Map.of("name", "Env", "attributes", Map.of("value", "staging"))));
        assertThat(resolver.value("#{#feature.tags}")).isEqualTo(Map.of("payments", Map.of()));
    }

    @Test
    void doesNotCascadeBeanLookupsAcrossEnclosingLifetimes() {
        AtomicInteger featureBeanLookups = new AtomicInteger();
        AtomicInteger scenarioBeanLookups = new AtomicInteger();
        Lifetime featureLifetime = new CountingBeanLifetime(featureBeanLookups);
        Lifetime scenarioLifetime = new CountingBeanLifetime(scenarioBeanLookups);

        ExpressionEngine beanEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return context.bean(expression.strip()).map(clazz::cast);
            }
        };
        InterpolatingResolvers beanResolvers = new InterpolatingResolvers(
                DefaultInterpolator.of(ValueSyntax.DEFAULT, beanEngine), context(Map.of()));

        Node feature = new Leaf(descriptor("f1", Descriptor.Kind.FEATURE, "F", "feature"),
                List.of(), List.of(), List.of(), l -> { });
        Node scenario = new Leaf(descriptor("s1", Descriptor.Kind.SCENARIO, "S", "scenario"),
                List.of(), List.of(), List.of(), l -> { });

        Resolver featureResolver = beanResolvers.resolver(List.of(feature), null, featureLifetime);
        Resolver scenarioResolver = beanResolvers.resolver(List.of(feature, scenario), featureResolver,
                scenarioLifetime);

        assertThat(scenarioResolver.value("#{missingBean}")).isNull();
        assertThat(scenarioBeanLookups.get()).isEqualTo(1);
        assertThat(featureBeanLookups.get()).isZero();
    }

    @Test
    void anEngineAddedToTheScopeAfterItsResolverWasUsedEvaluatesItsExpressions() {
        Node scenario = new Leaf(descriptor("s1", Descriptor.Kind.SCENARIO, "S", "scenario"),
                List.of(), List.of(), List.of(), l -> { });
        Lifetime lifetime = TestLifetime.root().open("scenario");
        Resolver resolver = resolvers.resolver(List.of(scenario), null, lifetime);

        assertThat(resolver.value("#{#scenario.name}")).as("the run's engine, before a scope's is added")
                .isEqualTo("S");

        lifetime.addInstance(ExpressionEngine.class, new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.of(clazz.cast("scoped " + expression.strip()));
            }
        });

        assertThat(resolver.value("#{#scenario.name}")).isEqualTo("scoped #scenario.name");
    }

    @Test
    void theRunsConfigurationInTheLifetimeDoesNotHideTheBaseButAScopesDoes() {
        Configuration run = configuration(Map.of("env.target", "from-run-configuration"));
        InterpolatingResolvers withRun = new InterpolatingResolvers(
                DefaultInterpolator.of(ValueSyntax.DEFAULT, new VariableEngine()), CONFIGURATION, run);
        Node scenario = new Leaf(descriptor("s1", Descriptor.Kind.SCENARIO, "S", "scenario"),
                List.of(), List.of(), List.of(), l -> { });
        TestLifetime root = TestLifetime.root();
        root.addInstance(Configuration.class, run);
        Lifetime lifetime = root.open("scenario");

        assertThat(withRun.resolver(List.of(scenario), null, lifetime).text("${env.target}")).isEqualTo("staging");

        lifetime.addInstance(Configuration.class, configuration(Map.of("env.target", "scoped")));

        assertThat(withRun.resolver(List.of(scenario), null, lifetime).text("${env.target}")).isEqualTo("scoped");
    }

    private static Configuration configuration(Map<String, String> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.ofNullable(values.get(key)).map(clazz::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }

    private static final class CountingBeanLifetime implements Lifetime {
        private final AtomicInteger lookups;

        private CountingBeanLifetime(AtomicInteger lookups) {
            this.lookups = lookups;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            throw new NoSuchElementException(type.getName());
        }

        @Override
        public Optional<Object> findInstance(String name) {
            lookups.incrementAndGet();
            return Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String scope) {
            return new CountingBeanLifetime(lookups);
        }

        @Override
        public void close() {}
    }

    @Test
    void engineResolvesScopedBeansViaLifetimeWhileCachingAncestorNames() {
        AtomicInteger featureNameEvals = new AtomicInteger();
        ExpressionEngine beanAndCounterEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                String trimmed = expression.strip();
                if (trimmed.equals("#next")) {
                    return Optional.of(clazz.cast("feature-" + featureNameEvals.incrementAndGet()));
                }
                if (trimmed.startsWith("@")) {
                    String beanName = trimmed.substring(1);
                    return context.bean(beanName).map(clazz::cast);
                }
                return Optional.empty();
            }
        };
        InterpolatingResolvers beanResolvers = new InterpolatingResolvers(
                DefaultInterpolator.of(ValueSyntax.DEFAULT, beanAndCounterEngine), context(Map.of()));

        Lifetime runLifetime = new ScopedBeanLifetime(null, Map.of("shared", "run-shared"));
        List<String> seen = Collections.synchronizedList(new ArrayList<>());

        Leaf step1 = new Leaf(descriptor("step-1", Descriptor.Kind.STEP, "Given step", null), List.of(),
                List.of(), List.of(), lifetime -> {
            Resolver r = lifetime.getInstance(Resolver.class);
            seen.add(r.text("${feature.name}|#{@shared}|#{@scoped}"));
        });
        Leaf step2 = new Leaf(descriptor("step-2", Descriptor.Kind.STEP, "Given step", null), List.of(),
                List.of(), List.of(), lifetime -> {
            Resolver r = lifetime.getInstance(Resolver.class);
            seen.add(r.text("${feature.name}|#{@shared}|#{@scoped}"));
        });
        Container s1 = new Container(descriptor("s1", Descriptor.Kind.SCENARIO, "One #{ @scoped }", "scenario"), 1,
                OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step1));
        Container s2 = new Container(descriptor("s2", Descriptor.Kind.SCENARIO, "Two #{ @scoped }", "scenario"), 1,
                OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step2));
        Container feature = new Container(descriptor("f1", Descriptor.Kind.FEATURE, "F #{#next}", "feature"), 1,
                OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(s1, s2));

        Result result = new DefaultEngine(beanResolvers, 1, Clock.systemUTC())
                .run(feature, runLifetime, event -> { });

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(featureNameEvals.get()).isEqualTo(1);
        assertThat(seen).containsExactly(
                "F feature-1|run-shared|scenario-1",
                "F feature-1|run-shared|scenario-2");
    }

    private static final class ScopedBeanLifetime implements Lifetime {
        private final @Nullable ScopedBeanLifetime parent;
        private final Map<String, Object> named;
        private final Map<Class<?>, Object> instances = new ConcurrentHashMap<>();
        private final AtomicInteger counter = new AtomicInteger();

        private ScopedBeanLifetime(@Nullable ScopedBeanLifetime parent, Map<String, Object> named) {
            this.parent = parent;
            this.named = named;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Object found = instances.get(type);
            if (found != null) {
                return type.cast(found);
            }
            if (parent != null) {
                return parent.getInstance(type);
            }
            throw new NoSuchElementException(type.getName());
        }

        @Override
        public Optional<Object> findInstance(String name) {
            Object found = named.get(name);
            if (found != null) {
                return Optional.of(found);
            }
            return parent != null ? parent.findInstance(name) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String childScope) {
            Map<String, Object> childNamed = "scenario".equals(childScope)
                    ? Map.of("scoped", "scenario-" + counter.incrementAndGet())
                    : Map.of();
            return new ScopedBeanLifetime(this, childNamed);
        }

        @Override
        public void close() { }
    }

    private static Node node(String id, Descriptor.Kind kind, String name) {
        return new Leaf(descriptor(id, kind, name, null), List.of(), List.of(), List.of(), lifetime -> { });
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name, @Nullable String scope) {
        return new Descriptor(id, kind, name, scope, null, Location.UNKNOWN, List.of());
    }

    private static ExpressionContext context(Map<String, Object> variables) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(variables.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
    }

    /** An expression language of one form: {@code #variable} or {@code #variable.key} of a map. */
    private static final class VariableEngine implements ExpressionEngine {

        @Override
        public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
            String body = expression.strip();
            if (!body.startsWith("#")) {
                throw new ExpressionException("not an expression this engine reads: " + expression);
            }
            String[] parts = body.substring(1).split("\\.", 2);
            Object value = context.variable(parts[0])
                    .orElseThrow(() -> new ExpressionException("no variable " + parts[0]));
            if (parts.length == 2) {
                value = value instanceof Map<?, ?> map ? map.get(parts[1]) : null;
            }
            return Optional.ofNullable(value).map(clazz::cast);
        }
    }
}
