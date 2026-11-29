package io.pickleflow.platform;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.ExampleRow;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.query.ModelQueryTarget;
import io.pickleflow.gherkin.query.Queries;
import io.pickleflow.gherkin.syntax.StepMatcher;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.UndefinedStepException;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.Middleware;
import io.pickleflow.processor.api.ScopeTarget;
import io.pickleflow.processor.api.SpecificationEvent;
import io.pickleflow.processor.api.StepCall;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Assembles executable {@link Suite} trees from parsed {@link Feature}s and a merged {@link GlueDefinition},
 * dispatching literal steps via an O(1) index, parameterized/regex steps via kind-partitioned {@link StepMatcher}s
 * backed by a thread-safe match cache, bucketing {@code @Group} tags, pre-compiling {@code @Where} filters and
 * scoped middlewares, and publishing {@link SpecificationEvent}s.
 */
public final class GherkinSuiteAssembler {

    private record ScenarioEntry(@Nullable Rule rule, Scenario scenario) {}

    private record EffectiveStep(StepKeyword effectiveKeyword, StepNode node) {}

    private record CompiledMiddleware(GlueDefinition.MiddlewareBinding binding, @Nullable QueryExpression whereQuery) {}

    private record CompiledStep(GlueDefinition.StepBinding binding, @Nullable QueryExpression whereQuery) {}

    private record StepLookupKey(StepKeyword keyword, String text, StepType.Argument argument) {}

    private record LeafEntry(ScenarioEntry scenarioEntry, DefaultSuite leafSuite) {}

    private record CachedCandidate(CompiledStep step, List<StepMatcher.ArgumentSpan> arguments) {}

    private record GroupBucketKey(GlueDefinition.GroupTagBinding groupTag, String value, Tag tag) {
        @Override
        public boolean equals(@Nullable Object o) {
            return o instanceof GroupBucketKey that
                    && groupTag.annotationType().equals(that.groupTag.annotationType())
                    && value.equals(that.value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(groupTag.annotationType(), value);
        }
    }

    /** Interpolated steps can produce any number of distinct texts; past this many, matches are not cached. */
    private static final int MAX_CACHED_STEP_TEXTS = 8_192;

    private final GlueDefinition glue;
    private final Map<Middleware.Scope, List<CompiledMiddleware>> middlewaresByScope;
    private final Map<String, CompiledStep> stepsById;
    private final Map<String, List<CompiledStep>> literalStepsByText;
    private final StepMatcher givenMatcher;
    private final StepMatcher whenMatcher;
    private final StepMatcher thenMatcher;
    private final StepMatcher anyMatcher;
    private final ConcurrentHashMap<StepLookupKey, List<CachedCandidate>> matchCache = new ConcurrentHashMap<>();

    /**
     * Creates an assembler pre-grouping middlewares by scope, pre-parsing {@code @Where} queries,
     * indexing literal steps, and compiling kind-partitioned {@link StepMatcher}s.
     *
     * @param glue merged glue definition
     */
    public GherkinSuiteAssembler(GlueDefinition glue) {
        this.glue = Objects.requireNonNull(glue, "glue");

        Map<Middleware.Scope, List<CompiledMiddleware>> groupedMw = new EnumMap<>(Middleware.Scope.class);
        for (GlueDefinition.MiddlewareBinding mw : glue.middlewares()) {
            @Nullable QueryExpression parsedWhere = compileWhere(mw.where());
            groupedMw.computeIfAbsent(mw.scope(), k -> new ArrayList<>())
                    .add(new CompiledMiddleware(mw, parsedWhere));
        }
        Map<Middleware.Scope, List<CompiledMiddleware>> frozenMw = new EnumMap<>(Middleware.Scope.class);
        for (var entry : groupedMw.entrySet()) {
            frozenMw.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.middlewaresByScope = frozenMw;

        Map<String, CompiledStep> byId = new LinkedHashMap<>();
        Map<String, List<CompiledStep>> mutableLiterals = new HashMap<>();
        List<StepType> givenTypes = new ArrayList<>();
        List<StepType> whenTypes = new ArrayList<>();
        List<StepType> thenTypes = new ArrayList<>();
        List<StepType> anyTypes = new ArrayList<>();

        for (GlueDefinition.StepBinding binding : glue.steps()) {
            StepType type = binding.stepType();
            @Nullable QueryExpression parsedWhere = compileWhere(binding.where());
            CompiledStep compiledStep = new CompiledStep(binding, parsedWhere);
            if (byId.putIfAbsent(type.id(), compiledStep) != null) {
                throw new IllegalStateException("Duplicate StepType id: " + type.id());
            }
            if (isLiteralStep(type)) {
                mutableLiterals.computeIfAbsent(type.pattern(), k -> new ArrayList<>()).add(compiledStep);
            } else {
                anyTypes.add(type);
                switch (type.kind()) {
                    case GIVEN -> givenTypes.add(type);
                    case WHEN -> whenTypes.add(type);
                    case THEN -> thenTypes.add(type);
                    case ANY -> {
                        givenTypes.add(type);
                        whenTypes.add(type);
                        thenTypes.add(type);
                    }
                }
            }
        }

        this.stepsById = byId.isEmpty() ? Map.of() : Map.copyOf(byId);
        Map<String, List<CompiledStep>> frozenLiterals = new HashMap<>(mutableLiterals.size());
        for (var entry : mutableLiterals.entrySet()) {
            frozenLiterals.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.literalStepsByText = frozenLiterals.isEmpty() ? Map.of() : Map.copyOf(frozenLiterals);

        this.givenMatcher = givenTypes.isEmpty() ? StepMatcher.empty() : StepMatcher.of(givenTypes, glue.parameterTypes());
        this.whenMatcher = whenTypes.isEmpty() ? StepMatcher.empty() : StepMatcher.of(whenTypes, glue.parameterTypes());
        this.thenMatcher = thenTypes.isEmpty() ? StepMatcher.empty() : StepMatcher.of(thenTypes, glue.parameterTypes());
        this.anyMatcher = anyTypes.isEmpty() ? StepMatcher.empty() : StepMatcher.of(anyTypes, glue.parameterTypes());
    }

    /**
     * Attaches {@link Middleware.Scope#SUITE} middlewares matching {@code features} onto {@code suite}.
     *
     * @param suite    root suite
     * @param features selected features
     * @return wrapped suite
     */
    public Suite wrapSuite(Suite suite, List<Feature> features) {
        Objects.requireNonNull(suite, "suite");
        Objects.requireNonNull(features, "features");
        Suite wrapped = suite;
        ScopeTarget target = new DefaultScopeTarget(null, null, null, null);
        for (CompiledMiddleware compiled : middlewaresFor(Middleware.Scope.SUITE)) {
            QueryExpression where = compiled.whereQuery();
            if (where != null && features.stream().noneMatch(f -> Queries.matches(f, where))) {
                continue;
            }
            GlueDefinition.MiddlewareBinding mw = compiled.binding();
            wrapped = wrapped.around(mw.order(), (ctx, next) -> mw.middleware().execute(ctx, target, next));
        }
        return wrapped;
    }

    /**
     * Builds one {@link Suite} per {@link Feature}, complete with feature events, {@code @Meta @Group} bucketing,
     * scenario {@link io.pickleflow.injection.api.ObjectFactory} glue registrations, middlewares, and step dispatch.
     *
     * @param features    selected features
     * @param factory     suite factory
     * @param strategy    default feature suite concurrency strategy
     * @param concurrency concurrency cap when {@code strategy} is {@link Group.Strategy#POOL}
     * @return feature suites in declaration order
     */
    public List<Suite> buildFeatureSuites(
            List<Feature> features,
            SuiteFactory factory,
            Group.Strategy strategy,
            int concurrency) {
        Objects.requireNonNull(features, "features");
        Objects.requireNonNull(factory, "factory");
        Objects.requireNonNull(strategy, "strategy");
        List<Suite> result = new ArrayList<>(features.size());
        for (Feature feature : features) {
            result.add(buildFeatureSuite(feature, factory, strategy, concurrency));
        }
        return result.isEmpty() ? List.of() : List.copyOf(result);
    }

    private Suite buildFeatureSuite(
            Feature feature,
            SuiteFactory factory,
            Group.Strategy strategy,
            int concurrency) {
        NodeMetadata.ExecutionMode featureMode = strategy == Group.Strategy.SERIAL
                ? NodeMetadata.ExecutionMode.SERIAL
                : (strategy == Group.Strategy.PARALLEL
                        ? NodeMetadata.ExecutionMode.PARALLEL
                        : NodeMetadata.ExecutionMode.POOL);
        Suite featureSuite = createSuite(factory, feature.name(), strategy, concurrency);
        featureSuite = ((DefaultSuite) featureSuite).withMetadata(new NodeMetadata(
                NodeMetadata.Kind.FEATURE,
                featureMode,
                null,
                feature.sourceUri(),
                feature.line(),
                tagNames(feature.tags())));
        featureSuite = featureSuite.around(Integer.MIN_VALUE, (ctx, next) -> {
            Instant started = Instant.now();
            ctx.events().publish(new SpecificationEvent.FeatureStarted(started, feature));
            @Nullable Throwable failure = null;
            try {
                next.proceed(ctx);
            } catch (Throwable err) {
                failure = err;
                throw err;
            } finally {
                Instant ended = Instant.now();
                Status status = DefaultSuite.statusOf(failure);
                ctx.events().publish(new SpecificationEvent.FeatureFinished(
                        ended, feature, status, Duration.between(started, ended), failure));
            }
        });

        ScopeTarget featureTarget = new DefaultScopeTarget(feature, null, null, null);
        for (CompiledMiddleware compiled : middlewaresFor(Middleware.Scope.FEATURE)) {
            QueryExpression where = compiled.whereQuery();
            if (where != null && !Queries.matches(feature, where)) {
                continue;
            }
            GlueDefinition.MiddlewareBinding mw = compiled.binding();
            featureSuite = featureSuite.around(mw.order(),
                    (ctx, next) -> mw.middleware().execute(ctx, featureTarget, next));
        }

        List<ScenarioEntry> entries = collectScenarios(feature);
        List<GlueDefinition.GroupTagBinding> groupTags = glue.groupTags();
        Map<GroupBucketKey, List<LeafEntry>> buckets = new LinkedHashMap<>();
        List<LeafEntry> ungrouped = new ArrayList<>();
        Map<Scenario, DefaultSuite> leafByScenario = new IdentityHashMap<>();

        for (ScenarioEntry entry : entries) {
            @Nullable GroupBucketKey matchedBucket = null;
            if (!groupTags.isEmpty()) {
                List<Tag> effTags = EffectiveTags.of(feature, entry.rule(), entry.scenario());
                for (GlueDefinition.GroupTagBinding tagBinding : groupTags) {
                    Tag found = findGroupTag(effTags, tagBinding);
                    if (found != null) {
                        String keyVal = found.value().map(String::valueOf).orElse("");
                        matchedBucket = new GroupBucketKey(tagBinding, keyVal, found);
                        break;
                    }
                }
            }
            NodeMetadata.ExecutionMode leafMode = matchedBucket != null
                    ? executionModeForStrategy(matchedBucket.groupTag().strategy())
                    : featureMode;
            @Nullable String groupDisplayName = matchedBucket != null
                    ? groupDisplayName(matchedBucket)
                    : null;
            DefaultSuite scenarioLeaf = buildScenarioSuite(
                    feature, entry.rule(), entry.scenario(), factory, leafMode, groupDisplayName);
            leafByScenario.put(entry.scenario(), scenarioLeaf);
            LeafEntry leafEntry = new LeafEntry(entry, scenarioLeaf);
            if (matchedBucket != null) {
                buckets.computeIfAbsent(matchedBucket, k -> new ArrayList<>()).add(leafEntry);
            } else {
                ungrouped.add(leafEntry);
            }
        }

        int featureMaxConcurrency = ((DefaultSuite) featureSuite).maxConcurrency();
        featureSuite = appendLogicalScenarios(
                (DefaultSuite) featureSuite, feature, feature.scenarios(),
                leafByScenario, featureMode, featureMaxConcurrency);
        for (Rule rule : feature.rules()) {
            DefaultSuite ruleSuite = new DefaultSuite(rule.name(), featureMaxConcurrency)
                    .withMetadata(new NodeMetadata(
                            NodeMetadata.Kind.RULE,
                            featureMode,
                            null,
                            rule.sourceUri() != null ? rule.sourceUri() : feature.sourceUri(),
                            rule.line(),
                            tagNames(rule.tags())));
            ruleSuite = appendLogicalScenarios(
                    ruleSuite, feature, rule.scenarios(),
                    leafByScenario, featureMode, featureMaxConcurrency);
            featureSuite = featureSuite.add(ruleSuite);
        }

        if (!buckets.isEmpty()) {
            List<CompiledMiddleware> groupMws = middlewaresFor(Middleware.Scope.GROUP);
            List<CompiledMiddleware> workerMws = middlewaresFor(Middleware.Scope.WORKER);
            List<DefaultSuite> execGroups = new ArrayList<>(buckets.size() + 1);

            for (var bucket : buckets.entrySet()) {
                GroupBucketKey key = bucket.getKey();
                GlueDefinition.GroupTagBinding cfg = key.groupTag();
                String displayName = groupDisplayName(key);
                Suite bucketSuite = createSuite(factory, displayName, cfg.strategy(), cfg.concurrency());
                bucketSuite = ((DefaultSuite) bucketSuite).withMetadata(new NodeMetadata(
                        NodeMetadata.Kind.GROUP,
                        NodeMetadata.executionModeFor(((DefaultSuite) bucketSuite).maxConcurrency()),
                        displayName,
                        feature.sourceUri(),
                        feature.line(),
                        Set.of()));
                ScopeTarget bucketTarget = new DefaultScopeTarget(feature, null, null, key.tag());
                for (CompiledMiddleware compiled : groupMws) {
                    if (matchesBucketMiddleware(compiled, cfg.annotationType(), feature, bucket.getValue())) {
                        GlueDefinition.MiddlewareBinding mw = compiled.binding();
                        bucketSuite = bucketSuite.around(mw.order(),
                                (ctx, next) -> mw.middleware().execute(ctx, bucketTarget, next));
                    }
                }
                for (CompiledMiddleware compiled : workerMws) {
                    if (matchesBucketMiddleware(compiled, cfg.annotationType(), feature, bucket.getValue())) {
                        GlueDefinition.MiddlewareBinding mw = compiled.binding();
                        bucketSuite = bucketSuite.aroundWorker(mw.order(),
                                (ctx, next) -> mw.middleware().execute(ctx, bucketTarget, next));
                    }
                }
                for (LeafEntry leaf : bucket.getValue()) {
                    bucketSuite = bucketSuite.add(leaf.leafSuite());
                }
                execGroups.add((DefaultSuite) bucketSuite);
            }

            if (!ungrouped.isEmpty()) {
                Suite ungroupedSuite = createSuite(factory, "ungrouped", strategy, concurrency);
                ungroupedSuite = ((DefaultSuite) ungroupedSuite).withMetadata(new NodeMetadata(
                        NodeMetadata.Kind.GROUP,
                        NodeMetadata.executionModeFor(((DefaultSuite) ungroupedSuite).maxConcurrency()),
                        "ungrouped",
                        feature.sourceUri(),
                        feature.line(),
                        Set.of()));
                for (LeafEntry leaf : ungrouped) {
                    ungroupedSuite = ungroupedSuite.add(leaf.leafSuite());
                }
                execGroups.add((DefaultSuite) ungroupedSuite);
            }
            featureSuite = ((DefaultSuite) featureSuite).withExecutionGroups(execGroups);
        }
        return featureSuite;
    }

    private DefaultSuite buildScenarioSuite(
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            SuiteFactory factory,
            NodeMetadata.ExecutionMode executionMode,
            @Nullable String groupName) {
        @Nullable URI sourceUri = scenario.sourceUri() != null ? scenario.sourceUri() : feature.sourceUri();
        int line = scenario.origin() != null && scenario.origin().location().line() > 0
                ? scenario.origin().location().line()
                : scenario.line();
        Set<String> effectiveTagNames = tagNames(EffectiveTags.of(feature, rule, scenario));

        Suite scenarioSuite = factory.serial(scenarioDisplayName(scenario));
        scenarioSuite = ((DefaultSuite) scenarioSuite).withMetadata(new NodeMetadata(
                NodeMetadata.Kind.SCENARIO,
                executionMode,
                groupName,
                sourceUri,
                line,
                effectiveTagNames));

        List<Class<?>> glueClasses = glue.glueClasses();
        if (!glueClasses.isEmpty()) {
            var glueFactories = glue.glueFactories();
            scenarioSuite = scenarioSuite.around(Integer.MIN_VALUE + 1, (ctx, next) -> {
                for (Class<?> glueClass : glueClasses) {
                    Function<io.pickleflow.injection.api.ObjectFactory, ?> glueFactory = glueFactories.get(glueClass);
                    if (glueFactory != null && ctx.objects() instanceof ObjectFactories.FactoryCapable fc) {
                        fc.registerFactory(glueClass, glueFactory);
                    } else {
                        ctx.objects().register(glueClass);
                    }
                }
                next.proceed(ctx);
            });
        }

        List<EffectiveStep> effectiveSteps = collectEffectiveSteps(feature, rule, scenario);
        AtomicInteger executedUpTo = new AtomicInteger();
        scenarioSuite = scenarioSuite.around(Integer.MIN_VALUE, (ctx, next) -> {
            executedUpTo.set(0);
            Instant started = Instant.now();
            ctx.events().publish(new SpecificationEvent.ScenarioStarted(started, feature, rule, scenario));
            @Nullable Throwable failure = null;
            try {
                next.proceed(ctx);
            } catch (Throwable err) {
                failure = err;
                throw err;
            } finally {
                Instant ended = Instant.now();
                if (failure != null) {
                    int done = executedUpTo.get();
                    for (int i = done; i < effectiveSteps.size(); i++) {
                        ctx.events().publish(new SpecificationEvent.StepFinished(
                                ended, feature, rule, scenario, effectiveSteps.get(i).node(),
                                Status.SKIPPED, Duration.ZERO, null));
                    }
                }
                Status status = DefaultSuite.statusOf(failure);
                ctx.events().publish(new SpecificationEvent.ScenarioFinished(
                        ended, feature, rule, scenario, status, Duration.between(started, ended), failure));
            }
        });

        List<CompiledMiddleware> scenarioMws = middlewaresFor(Middleware.Scope.SCENARIO);
        List<CompiledMiddleware> stepMws = middlewaresFor(Middleware.Scope.STEP);
        if (!scenarioMws.isEmpty() || !stepMws.isEmpty()) {
            ModelQueryTarget queryTarget = ModelQueryTarget.of(feature, rule, scenario);
            ScopeTarget scopeTarget = new DefaultScopeTarget(feature, rule, scenario, null);
            for (CompiledMiddleware compiled : scenarioMws) {
                QueryExpression where = compiled.whereQuery();
                if (where == null || where.matches(queryTarget)) {
                    GlueDefinition.MiddlewareBinding mw = compiled.binding();
                    scenarioSuite = scenarioSuite.around(mw.order(),
                            (ctx, next) -> mw.middleware().execute(ctx, scopeTarget, next));
                }
            }
            for (CompiledMiddleware compiled : stepMws) {
                QueryExpression where = compiled.whereQuery();
                if (where == null || where.matches(queryTarget)) {
                    GlueDefinition.MiddlewareBinding mw = compiled.binding();
                    scenarioSuite = scenarioSuite.aroundEach(mw.order(),
                            (ctx, next) -> mw.middleware().execute(ctx, scopeTarget, next));
                }
            }
        }

        for (int i = 0; i < effectiveSteps.size(); i++) {
            final int stepIndex = i;
            EffectiveStep step = effectiveSteps.get(i);
            scenarioSuite = scenarioSuite.add(step.node().text(), ctx -> {
                Instant started = Instant.now();
                ctx.events().publish(new SpecificationEvent.StepStarted(started, feature, rule, scenario, step.node()));
                @Nullable Throwable failure = null;
                try {
                    executeStep(feature, rule, scenario, step.effectiveKeyword(), step.node(), ctx);
                } catch (Throwable err) {
                    failure = err;
                    throw err;
                } finally {
                    executedUpTo.set(stepIndex + 1);
                    Instant ended = Instant.now();
                    Status status = DefaultSuite.statusOf(failure);
                    ctx.events().publish(new SpecificationEvent.StepFinished(
                            ended, feature, rule, scenario, step.node(), status,
                            Duration.between(started, ended), failure));
                }
            });
        }
        return (DefaultSuite) scenarioSuite;
    }

    private void executeStep(
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            StepKeyword keyword,
            StepNode step,
            Context ctx) throws Throwable {
        StepNode effectiveStep = step;
        if (needsRuntimeInterpolation(step)) {
            Interpolator interpolator = DefaultInterpolator.of(ValueSyntax.DEFAULT, ctx.expressions());
            effectiveStep = interpolator.resolve(step, stepExpressionContext(feature, rule, scenario, ctx));
        }

        StepType.Argument argument = actualArgument(effectiveStep);
        StepLookupKey key = new StepLookupKey(keyword, effectiveStep.text(), argument);
        @Nullable List<CachedCandidate> candidates = matchCache.get(key);
        if (candidates == null) {
            candidates = computeCandidates(keyword, effectiveStep.text(), argument);
            if (matchCache.size() < MAX_CACHED_STEP_TEXTS) {
                matchCache.putIfAbsent(key, candidates);
            }
        }

        if (candidates.size() == 1 && candidates.get(0).step().whereQuery() == null) {
            CachedCandidate winner = candidates.get(0);
            winner.step().binding().invoker().invoke(
                    ctx,
                    new DefaultStepCall(feature, rule, scenario, effectiveStep, winner.arguments()));
            return;
        }

        List<CachedCandidate> matched = new ArrayList<>(candidates.size());
        @Nullable ModelQueryTarget target = null;
        for (CachedCandidate candidate : candidates) {
            QueryExpression where = candidate.step().whereQuery();
            if (where == null) {
                matched.add(candidate);
            } else {
                if (target == null) {
                    target = ModelQueryTarget.of(feature, rule, scenario);
                }
                if (where.matches(target)) {
                    matched.add(candidate);
                }
            }
        }
        if (matched.isEmpty()) {
            throw new UndefinedStepException(
                    keyword.name(), effectiveStep.text(), StepSnippets.suggest(keyword, effectiveStep));
        }
        if (matched.size() > 1) {
            throw new IllegalStateException("Ambiguous step definitions matched '"
                    + keyword + " " + effectiveStep.text() + "': "
                    + matched.stream().map(m -> m.step().binding().stepType().id()).toList());
        }
        CachedCandidate winner = matched.get(0);
        winner.step().binding().invoker().invoke(
                ctx,
                new DefaultStepCall(feature, rule, scenario, effectiveStep, winner.arguments()));
    }

    private List<CachedCandidate> computeCandidates(
            StepKeyword keyword,
            String text,
            StepType.Argument argument) {
        List<CachedCandidate> candidates = new ArrayList<>();
        @Nullable List<CompiledStep> literals = literalStepsByText.get(text);
        if (literals != null) {
            for (CompiledStep literal : literals) {
                StepType stepType = literal.binding().stepType();
                if (stepType.kind().matches(keyword) && matchesArgument(stepType.argument(), argument)) {
                    candidates.add(new CachedCandidate(literal, List.of()));
                }
            }
        }
        for (StepMatcher.Match match : matcherFor(keyword).match(keyword, text, 0)) {
            CompiledStep step = stepsById.get(match.stepType().id());
            if (step != null && matchesArgument(step.binding().stepType().argument(), argument)) {
                candidates.add(new CachedCandidate(step, match.arguments()));
            }
        }
        return candidates.isEmpty() ? List.of() : List.copyOf(candidates);
    }

    private static DefaultSuite appendLogicalScenarios(
            DefaultSuite container,
            Feature feature,
            List<Scenario> scenarios,
            Map<Scenario, DefaultSuite> leafByScenario,
            NodeMetadata.ExecutionMode featureMode,
            int maxConcurrency) {
        int i = 0;
        while (i < scenarios.size()) {
            Scenario scenario = scenarios.get(i);
            ExampleRow origin = scenario.origin();
            if (origin == null) {
                DefaultSuite leaf = Objects.requireNonNull(leafByScenario.get(scenario));
                container = (DefaultSuite) container.add(leaf);
                i++;
                continue;
            }
            Scenario outline = origin.outline();
            @Nullable URI outlineUri = outline.sourceUri() != null ? outline.sourceUri() : feature.sourceUri();
            DefaultSuite outlineSuite = new DefaultSuite(outline.name(), maxConcurrency)
                    .withMetadata(new NodeMetadata(
                            NodeMetadata.Kind.OUTLINE,
                            featureMode,
                            null,
                            outlineUri,
                            outline.line(),
                            tagNames(outline.tags())));
            while (i < scenarios.size()) {
                Scenario candidate = scenarios.get(i);
                ExampleRow candidateOrigin = candidate.origin();
                if (candidateOrigin == null || candidateOrigin.outline() != outline) {
                    break;
                }
                outlineSuite = (DefaultSuite) outlineSuite.add(
                        Objects.requireNonNull(leafByScenario.get(candidate)));
                i++;
            }
            container = (DefaultSuite) container.add(outlineSuite);
        }
        return container;
    }

    private static String groupDisplayName(GroupBucketKey key) {
        GlueDefinition.GroupTagBinding cfg = key.groupTag();
        return cfg.groupName().isEmpty()
                ? cfg.tagName() + (key.value().isEmpty() ? "" : ":" + key.value())
                : cfg.groupName();
    }

    private static NodeMetadata.ExecutionMode executionModeForStrategy(Group.Strategy strategy) {
        return switch (strategy) {
            case SERIAL -> NodeMetadata.ExecutionMode.SERIAL;
            case PARALLEL -> NodeMetadata.ExecutionMode.PARALLEL;
            case POOL -> NodeMetadata.ExecutionMode.POOL;
        };
    }

    private static String scenarioDisplayName(Scenario scenario) {
        ExampleRow origin = scenario.origin();
        if (origin != null && scenario.name().equals(origin.outline().name())) {
            return scenario.name() + " [#" + origin.number() + "]";
        }
        return scenario.name();
    }

    private static Set<String> tagNames(List<Tag> tags) {
        if (tags.isEmpty()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>(tags.size());
        for (Tag tag : tags) {
            String raw = tag.name();
            if (raw.startsWith("@")) {
                raw = raw.substring(1);
            }
            if (!raw.isEmpty()) {
                names.add(raw);
            }
        }
        return names.isEmpty() ? Set.of() : Set.copyOf(names);
    }

    private static StepType.Argument actualArgument(StepNode step) {
        if (step.dataTable() != null) {
            return StepType.Argument.DATA_TABLE;
        }
        if (step.docString() != null) {
            return StepType.Argument.DOC_STRING;
        }
        return StepType.Argument.NONE;
    }

    private static boolean needsRuntimeInterpolation(StepNode step) {
        if (hasInterpolationToken(step.text())) {
            return true;
        }
        DataTable table = step.dataTable();
        if (table != null) {
            for (List<String> row : table.rows()) {
                for (String cell : row) {
                    if (hasInterpolationToken(cell)) {
                        return true;
                    }
                }
            }
        }
        DocString doc = step.docString();
        return doc != null && hasInterpolationToken(doc.content());
    }

    private static boolean hasInterpolationToken(String text) {
        return text.contains("#{") || text.contains("${");
    }

    private static ExpressionContext stepExpressionContext(
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            Context ctx) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return switch (name) {
                    case "feature" -> Optional.of(feature);
                    case "rule" -> Optional.ofNullable(rule);
                    case "scenario" -> Optional.of(scenario);
                    default -> ctx.configuration().get(name, String.class).map(value -> (Object) value);
                };
            }

            @Override
            public Optional<Object> bean(String name) {
                return ctx.objects().get(Object.class, name);
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
    }

    private StepMatcher matcherFor(StepKeyword keyword) {
        return switch (keyword) {
            case GIVEN -> givenMatcher;
            case WHEN -> whenMatcher;
            case THEN -> thenMatcher;
            case AND, BUT, STAR -> anyMatcher;
        };
    }

    private static boolean isLiteralStep(StepType type) {
        if (type.patternKind() != StepType.PatternKind.EXPRESSION) {
            return false;
        }
        String pattern = type.pattern();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '{' || c == '}' || c == '(' || c == ')' || c == '/' || c == '\\') {
                return false;
            }
        }
        return true;
    }

    private static @Nullable QueryExpression compileWhere(QueryExpression where) {
        QueryExpression resolved = where.resolve(Queries::parse);
        return resolved.isAll() ? null : resolved;
    }

    private List<CompiledMiddleware> middlewaresFor(Middleware.Scope scope) {
        return middlewaresByScope.getOrDefault(scope, List.of());
    }

    private static boolean matchesArgument(StepType.Argument expected, StepType.Argument actual) {
        return expected == StepType.Argument.ANY || expected == actual;
    }

    private static @Nullable Tag findGroupTag(List<Tag> tags, GlueDefinition.GroupTagBinding binding) {
        Tag found = findTag(tags, binding.tagName());
        if (found != null) {
            return found;
        }
        for (String alias : binding.aliases()) {
            found = findTag(tags, alias);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static boolean matchesBucketMiddleware(
            CompiledMiddleware compiled,
            Class<? extends Annotation> bucketAnnotation,
            Feature feature,
            List<LeafEntry> bucketLeaves) {
        Class<? extends Annotation> required = compiled.binding().groupTagType();
        if (required != null && !required.equals(bucketAnnotation)) {
            return false;
        }
        QueryExpression where = compiled.whereQuery();
        if (where == null) {
            return true;
        }
        for (LeafEntry leaf : bucketLeaves) {
            ModelQueryTarget target = ModelQueryTarget.of(
                    feature, leaf.scenarioEntry().rule(), leaf.scenarioEntry().scenario());
            if (where.matches(target)) {
                return true;
            }
        }
        return false;
    }

    private static Suite createSuite(
            SuiteFactory factory,
            String name,
            Group.Strategy strategy,
            int concurrency) {
        return switch (strategy) {
            case SERIAL -> factory.serial(name);
            case PARALLEL -> factory.parallel(name);
            case POOL -> factory.pool(name, concurrency > 0 ? concurrency : 4);
        };
    }

    private static List<ScenarioEntry> collectScenarios(Feature feature) {
        List<ScenarioEntry> list = new ArrayList<>();
        for (Scenario s : feature.scenarios()) {
            list.add(new ScenarioEntry(null, s));
        }
        for (Rule r : feature.rules()) {
            for (Scenario s : r.scenarios()) {
                list.add(new ScenarioEntry(r, s));
            }
        }
        return list;
    }

    private static List<EffectiveStep> collectEffectiveSteps(
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario) {
        List<EffectiveStep> result = new ArrayList<>();
        StepKeyword[] last = {StepKeyword.GIVEN};
        if (feature.background() != null) {
            appendSteps(feature.background().steps(), last, result);
        }
        if (rule != null && rule.background() != null) {
            appendSteps(rule.background().steps(), last, result);
        }
        appendSteps(scenario.steps(), last, result);
        return result;
    }

    private static void appendSteps(List<StepNode> nodes, StepKeyword[] last, List<EffectiveStep> out) {
        for (StepNode node : nodes) {
            StepKeyword kw = node.keyword();
            if (kw == StepKeyword.GIVEN || kw == StepKeyword.WHEN || kw == StepKeyword.THEN) {
                last[0] = kw;
                out.add(new EffectiveStep(kw, node));
            } else if (kw == StepKeyword.STAR) {
                out.add(new EffectiveStep(kw, node));
            } else {
                out.add(new EffectiveStep(last[0], node));
            }
        }
    }

    private static Tag requireEffectiveTag(
            @Nullable Feature feature,
            @Nullable Rule rule,
            @Nullable Scenario scenario,
            String name,
            String[] aliases) {
        List<Tag> tags;
        if (scenario != null && feature != null) {
            tags = EffectiveTags.of(feature, rule, scenario);
        } else if (rule != null) {
            tags = rule.tags();
        } else if (feature != null) {
            tags = feature.tags();
        } else {
            throw new IllegalStateException("No Gherkin target available to resolve @" + name);
        }
        Tag found = findTag(tags, name);
        if (found == null) {
            for (String alias : aliases) {
                found = findTag(tags, alias);
                if (found != null) {
                    break;
                }
            }
        }
        if (found == null) {
            throw new IllegalStateException("Missing required @" + name + " tag on target");
        }
        return found;
    }

    private static @Nullable Tag findTag(List<Tag> tags, String name) {
        for (Tag tag : tags) {
            if (tag.matchesName(name)) {
                return tag;
            }
        }
        return null;
    }

    private static String unquote(String raw) {
        if (raw.length() < 2) {
            return raw;
        }
        char quote = raw.charAt(0);
        if ((quote != '"' && quote != '\'') || raw.charAt(raw.length() - 1) != quote) {
            return raw;
        }
        StringBuilder sb = new StringBuilder(raw.length() - 2);
        for (int i = 1; i < raw.length() - 1; i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length() - 1) {
                char next = raw.charAt(i + 1);
                if (next == '\\' || next == quote) {
                    sb.append(next);
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static final class DefaultScopeTarget implements ScopeTarget {

        private final @Nullable Feature feature;
        private final @Nullable Rule rule;
        private final @Nullable Scenario scenario;
        private final @Nullable Tag groupTag;

        private DefaultScopeTarget(
                @Nullable Feature feature,
                @Nullable Rule rule,
                @Nullable Scenario scenario,
                @Nullable Tag groupTag) {
            this.feature = feature;
            this.rule = rule;
            this.scenario = scenario;
            this.groupTag = groupTag;
        }

        @Override
        public @Nullable Feature feature() {
            return feature;
        }

        @Override
        public @Nullable Rule rule() {
            return rule;
        }

        @Override
        public @Nullable Scenario scenario() {
            return scenario;
        }

        @Override
        public Tag groupTag() {
            if (groupTag == null) {
                throw new IllegalStateException("No group tag is associated with this middleware scope");
            }
            return groupTag;
        }

        @Override
        public Tag requireTag(String name, String... aliases) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(aliases, "aliases");
            return requireEffectiveTag(feature, rule, scenario, name, aliases);
        }
    }

    private static final class DefaultStepCall implements StepCall {

        private final Feature feature;
        private final @Nullable Rule rule;
        private final Scenario scenario;
        private final StepNode step;
        private final List<StepMatcher.ArgumentSpan> arguments;

        private DefaultStepCall(
                Feature feature,
                @Nullable Rule rule,
                Scenario scenario,
                StepNode step,
                List<StepMatcher.ArgumentSpan> arguments) {
            this.feature = feature;
            this.rule = rule;
            this.scenario = scenario;
            this.step = step;
            this.arguments = arguments;
        }

        @Override
        public Feature feature() {
            return feature;
        }

        @Override
        public @Nullable Rule rule() {
            return rule;
        }

        @Override
        public Scenario scenario() {
            return scenario;
        }

        @Override
        public StepNode step() {
            return step;
        }

        @Override
        public String capture(int index) {
            if (index < 0 || index >= arguments.size()) {
                throw new IndexOutOfBoundsException(
                        "Capture index " + index + " out of bounds for step '" + step.text() + "'");
            }
            StepMatcher.ArgumentSpan span = arguments.get(index);
            return step.text().substring(span.offset(), span.end());
        }

        @Override
        public String unquotedCapture(int index) {
            return unquote(capture(index));
        }

        @Override
        public DataTable dataTable() {
            return Objects.requireNonNull(step.dataTable(),
                    "Expected DataTable argument for step: " + step.text());
        }

        @Override
        public DocString docString() {
            return Objects.requireNonNull(step.docString(),
                    "Expected DocString argument for step: " + step.text());
        }

        @Override
        public Tag requireTag(String name, String... aliases) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(aliases, "aliases");
            return requireEffectiveTag(feature, rule, scenario, name, aliases);
        }
    }
}
