package io.pickleflow.runtime.binding;

import io.pickleflow.gherkin.Outlines;
import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.ExampleRow;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.QueryTarget;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.StepProblems;
import io.pickleflow.platform.api.Action;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.ConfigurerDefinition;
import io.pickleflow.platform.api.Configurer;
import io.pickleflow.platform.api.Constraint;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Builds the execution tree of feature files from the glue of their compilation, as the runtime does when a run starts
 * and the processor does to report, when compiling, what would not run.
 *
 * <p>A feature, rule and scenario open the lifetimes of the scopes {@code feature}, {@code rule} and {@code scenario};
 * an outline holds one container per Examples table, which holds one scenario per row; a background's steps run first
 * in each scenario of its feature or rule. A step runs the step definition it matches, its captured values, table
 * cells and DocString resolved by the lifetime's {@link Resolver}; a step no definition matches is pending. A node's
 * own tags give its constraints; the tags in effect in a scenario its policies; the arounds of a scope wrap the
 * lifetimes of that scope their filter matches.</p>
 *
 * <p>A builder remembers the size each pool was first given, across the files it builds, so that every tag naming a
 * pool gives it one size.</p>
 */
public final class TreeBuilder {

    /**
     * What a feature file builds.
     *
     * @param features its features, each a {@link Descriptor.Kind#FEATURE FEATURE} container; none when it has errors
     * @param glue     the glue classes its steps and arounds run on
     * @param problems what is wrong in it, located in it: why it cannot run at all ({@link BuildProblem.Kind#ERROR}),
     *                 why some of its scenarios cannot ({@link BuildProblem.Kind#FAILING}: those scenarios are in
     *                 {@code features}, failing with why when they run, and the others run) and what does not stop
     *                 it from running ({@link BuildProblem.Kind#WARNING})
     */
    public record Built(List<Container> features, Set<Class<?>> glue, List<BuildProblem> problems) {

        /**
         * @throws NullPointerException if a component or element is {@code null}
         */
        public Built {
            features = List.copyOf(features);
            glue = Set.copyOf(glue);
            problems = List.copyOf(problems);
        }

        /**
         * @return why it cannot run at all, as lines of text
         */
        public List<String> errors() {
            return texts(BuildProblem.Kind.ERROR);
        }

        /**
         * @return why some of its scenarios cannot run, as lines of text
         */
        public List<String> failing() {
            return texts(BuildProblem.Kind.FAILING);
        }

        /**
         * @return what does not stop it from running, as lines of text
         */
        public List<String> warnings() {
            return texts(BuildProblem.Kind.WARNING);
        }

        private List<String> texts(BuildProblem.Kind kind) {
            return problems.stream().filter(problem -> problem.kind() == kind).map(BuildProblem::text).toList();
        }
    }

    private final List<StepDefinition> steps;
    private final Map<String, StepDefinition> byId = new HashMap<>();
    private final List<ParameterTypeDefinition> parameterTypes;
    private final List<AroundDefinition> arounds;
    private final List<ConfigurerDefinition> configurers;
    private final Map<String, TagDefinition> tags = new HashMap<>();
    private final ValueSyntax valueSyntax;
    private final Map<String, StepMatcher> matchers = new ConcurrentHashMap<>();
    /** The size each pool was first given, and by which tag, across the files built. */
    private final Map<String, Permit> pools = new HashMap<>();
    private final Map<String, String> poolTags = new HashMap<>();

    /**
     * @param steps          the step definitions
     * @param parameterTypes the parameter types their patterns may name
     * @param arounds        the arounds; those of the run's scope are left to the run
     * @param tags           the tags that constrain or give policies
     */
    public TreeBuilder(List<StepDefinition> steps, List<ParameterTypeDefinition> parameterTypes,
                       List<AroundDefinition> arounds, List<TagDefinition> tags) {
        this(steps, parameterTypes, arounds, tags, ValueSyntax.DEFAULT, List.of());
    }

    /**
     * @param steps          the step definitions
     * @param parameterTypes the parameter types their patterns may name
     * @param arounds        the arounds; those of the run's scope are left to the run
     * @param tags           the tags that constrain or give policies
     * @param valueSyntax    placeholder and expression syntax used for constraints and dynamic tag attributes
     */
    public TreeBuilder(List<StepDefinition> steps, List<ParameterTypeDefinition> parameterTypes,
                       List<AroundDefinition> arounds, List<TagDefinition> tags, ValueSyntax valueSyntax) {
        this(steps, parameterTypes, arounds, tags, valueSyntax, List.of());
    }

    /**
     * @param steps          the step definitions
     * @param parameterTypes the parameter types their patterns may name
     * @param arounds        the arounds; those of the run's scope are left to the run
     * @param tags           the tags that constrain or give policies
     * @param valueSyntax    placeholder and expression syntax used for constraints and dynamic tag attributes
     * @param configurers    query-selected configurers, outside tag definitions
     */
    public TreeBuilder(List<StepDefinition> steps, List<ParameterTypeDefinition> parameterTypes,
                       List<AroundDefinition> arounds, List<TagDefinition> tags, ValueSyntax valueSyntax,
                       List<ConfigurerDefinition> configurers) {
        this.steps = List.copyOf(steps);
        for (StepDefinition step : this.steps) {
            byId.putIfAbsent(step.type().id(), step);
        }
        this.parameterTypes = List.copyOf(parameterTypes);
        this.arounds = arounds.stream().filter(around -> !around.scope().equals("run")).toList();
        this.configurers = List.copyOf(configurers);
        for (TagDefinition tag : tags) {
            for (String name : tag.type().names()) {
                this.tags.putIfAbsent(key(name), tag);
            }
        }
        this.valueSyntax = Objects.requireNonNull(valueSyntax, "valueSyntax");
    }

    /**
     * @param path     the file's path, such as {@code features/checkout.feature}, which its node ids start with
     * @param uri      where it was read, its nodes' {@code uri}
     * @param features its features
     * @param checked  whether its text was checked as editors check it; when not, as for features read by a
     *                 {@code FeatureSource}, the steps no definition matches are warned of here
     * @return its tree, or why it cannot run
     */
    public Built build(String path, URI uri, List<Feature> features, boolean checked) {
        return build(path, uri, features, checked, Map.of());
    }

    /**
     * @param path        the file's path, such as {@code features/checkout.feature}, which its node ids start with
     * @param uri         where it was read, its nodes' {@code uri}
     * @param features    its features
     * @param checked     whether its text was checked as editors check it; when not, as for features read by a
     *                    {@code FeatureSource}, the steps no definition matches are warned of here
     * @param tagProblems what is wrong with the tags of its scenarios, by the line it is reported on: a scenario whose
     *                    keyword, tags or Examples are on such a line fails with it, and the others run
     * @return its tree, or why it cannot run
     */
    public synchronized Built build(String path, URI uri, List<Feature> features, boolean checked,
                                    Map<Integer, List<BuildProblem>> tagProblems) {
        FileBuild file = new FileBuild(path, uri, FeaturePaths.packageOf(path), checked, tagProblems);
        List<Container> built = new ArrayList<>();
        for (Feature feature : features) {
            built.add(file.feature(feature));
        }
        List<BuildProblem> problems = new ArrayList<>(file.errors);
        problems.addAll(file.glueErrors);
        boolean runs = problems.isEmpty();
        problems.addAll(file.failing);
        problems.addAll(file.warnings);
        return runs ? new Built(built, file.glue, problems) : new Built(List.of(), Set.of(), problems);
    }

    /** The step matcher of the features of {@code featurePackage}: the definitions and parameter types reaching it. */
    private StepMatcher matcher(String featurePackage) {
        return matchers.computeIfAbsent(featurePackage, pkg -> {
            Map<String, ParameterTypeSchema> schemas = new LinkedHashMap<>();
            for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
                schemas.put(builtIn.placeholder(), builtIn);
            }
            for (ParameterTypeDefinition definition : parameterTypes) {
                if (reaches(definition.featurePackage(), pkg)) {
                    schemas.put(definition.schema().placeholder(), definition.schema());
                }
            }
            List<StepType> types = steps.stream()
                    .filter(step -> reaches(step.featurePackage(), pkg))
                    .map(StepDefinition::type)
                    .toList();
            return StepMatcher.of(types, List.copyOf(schemas.values()));
        });
    }

    private static boolean reaches(@Nullable String gluePackage, String featurePackage) {
        return gluePackage == null || gluePackage.equals(featurePackage);
    }

    private @Nullable TagDefinition definition(Tag tag) {
        return tags.get(key(tag.name()));
    }

    private static String key(String name) {
        return (name.startsWith("@") ? name.substring(1) : name).toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------------------------------------
    // Constraints
    // ------------------------------------------------------------------------------------------------

    private static Lock lock(Tag tag, TagType type, TagDefinition.Resource resource, ValueSyntax valueSyntax) {
        String name = resource.name();
        if (name.isEmpty()) {
            name = text(constant(tag, type, "value", valueSyntax));
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("@" + type.name() + " names no shared resource: give @SharedResource "
                    + "a value, or the tag a value");
        }
        String access = resource.accessAttribute().isEmpty() ? resource.access().name()
                : text(constant(tag, type, resource.accessAttribute(), valueSyntax)).toUpperCase(Locale.ROOT);
        try {
            return new Lock(name, Lock.Access.valueOf(access));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("@" + type.name() + " gives the access '" + access + "', not READ or "
                    + "WRITE", e);
        }
    }

    private static Permit permit(Tag tag, TagType type, TagDefinition.Pool pool, ValueSyntax valueSyntax) {
        String name = pool.name();
        if (name.isEmpty() && type.attribute("value").isPresent()) {
            name = text(constant(tag, type, "value", valueSyntax));
        }
        if (name.isBlank()) {
            name = type.name();
        }
        return new Permit(name, pool.size());
    }

    /** Checks every tag naming a pool gives it one size, which the engine requires of a run. */
    private void agree(Permit permit, TagType type) {
        Permit first = pools.putIfAbsent(permit.pool(), permit);
        if (first == null) {
            poolTags.put(permit.pool(), type.name());
        } else if (first.size() != permit.size()) {
            throw new IllegalArgumentException("@" + type.name() + " gives pool '" + permit.pool() + "' "
                    + permit.size() + (permit.size() == 1 ? " permit" : " permits") + ", but @"
                    + poolTags.get(permit.pool()) + " gave it " + first.size() + "; every @Group naming a pool must "
                    + "give it the same size");
        }
    }

    /** The value {@code tag} gives {@code attribute}, else its default; it must be written as a constant. */
    private static @Nullable Object constant(Tag tag, TagType type, String attribute, ValueSyntax valueSyntax) {
        Map<String, Object> values;
        try {
            values = TagValues.values(type, tag);
        } catch (MetaTagException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        Object value = values.get(attribute);
        if (value == null) {
            value = type.attribute(attribute).map(TagAttribute::defaultValue).orElse(null);
        }
        if (value instanceof String text && !valueSyntax.find(text).isEmpty()) {
            throw new IllegalArgumentException("@" + type.name() + "'s attribute '" + attribute + "' gives a "
                    + "constraint, read before anything runs, so it must be a constant, not '" + text + "'");
        }
        return value;
    }

    private static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    // ------------------------------------------------------------------------------------------------
    // One file
    // ------------------------------------------------------------------------------------------------

    /** The build of one file. */
    private final class FileBuild {

        private final String path;
        private final URI uri;
        private final String featurePackage;
        private final boolean checked;
        private final Set<Class<?>> glue = new LinkedHashSet<>();
        private final List<BuildProblem> errors = new ArrayList<>();
        /** What is wrong with the glue itself, such as a {@code @Where} that cannot be read: every scenario misses it. */
        private final List<BuildProblem> glueErrors = new ArrayList<>();
        private final List<BuildProblem> failing = new ArrayList<>();
        private final Map<Integer, List<BuildProblem>> tagProblems;
        private final BindingResolver bindings = new BindingResolver(message -> glueErrors.add(
                BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.WHERE_INVALID, "", 0, message)));
        private final List<BuildProblem> warnings = new ArrayList<>();
        private final Map<String, Integer> idCounts = new HashMap<>();
        private @Nullable Feature feature;
        private @Nullable Rule rule;

        FileBuild(String path, URI uri, String featurePackage, boolean checked,
                  Map<Integer, List<BuildProblem>> tagProblems) {
            this.path = path;
            this.uri = uri;
            this.featurePackage = featurePackage;
            this.checked = checked;
            this.tagProblems = tagProblems;
        }

        Container feature(Feature feature) {
            this.feature = feature;
            List<Tag> tags = feature.tags();
            List<Node> children = new ArrayList<>();
            for (Scenario scenario : feature.scenarios()) {
                children.add(scenarioOrOutline(scenario, tags, feature.background(), null));
            }
            for (Rule rule : feature.rules()) {
                children.add(rule(rule, tags, feature.background()));
            }
            return container(Descriptor.Kind.FEATURE, feature.name(), "feature", feature.line(), feature.column(),
                    tags, feature.tags(), ModelQueryTarget.of(feature), feature.tags(), List.of(),
                    OnChildFailure.CONTINUE, children);
        }

        private Container rule(Rule rule, List<Tag> featureTags, @Nullable Background featureBackground) {
            List<Tag> tags = concat(featureTags, rule.tags());
            this.rule = rule;
            List<Node> children = new ArrayList<>();
            for (Scenario scenario : rule.scenarios()) {
                children.add(scenarioOrOutline(scenario, tags, featureBackground, rule.background()));
            }
            this.rule = null;
            return container(Descriptor.Kind.RULE, rule.name(), "rule", rule.line(), rule.column(), tags, rule.tags(),
                    new RuleTarget(currentFeature(), rule, tags), rule.tags(), List.of(), OnChildFailure.CONTINUE,
                    children);
        }

        private Container scenarioOrOutline(Scenario scenario, List<Tag> enclosingTags,
                                            @Nullable Background featureBackground,
                                            @Nullable Background ruleBackground) {
            if (!scenario.isOutline()) {
                return scenario(scenario, enclosingTags, featureBackground, ruleBackground);
            }
            List<Tag> outlineTags = concat(enclosingTags, scenario.tags());
            List<Scenario> rows = Outlines.expand(scenario);
            List<Node> tables = new ArrayList<>();
            int row = 0;
            for (Examples examples : scenario.examples()) {
                List<Node> scenarios = new ArrayList<>();
                for (int i = 0; i < examples.rows().size(); i++, row++) {
                    scenarios.add(scenario(rows.get(row), enclosingTags, featureBackground, ruleBackground));
                }
                tables.add(container(Descriptor.Kind.EXAMPLES, examples.name(), null, examples.line(),
                        examples.column(), concat(outlineTags, examples.tags()), examples.tags(), null, List.of(),
                        List.of(), OnChildFailure.CONTINUE, scenarios));
            }
            return container(Descriptor.Kind.OUTLINE, scenario.name(), null, scenario.line(), scenario.column(),
                    outlineTags, scenario.tags(), null, List.of(), List.of(), OnChildFailure.CONTINUE, tables);
        }

        /** A scenario, or a row of an outline, whose tags hold the outline's and the Examples'. */
        private Container scenario(Scenario scenario, List<Tag> enclosingTags, @Nullable Background featureBackground,
                                   @Nullable Background ruleBackground) {
            int errorsBefore = errors.size();
            Container built = scenarioNode(scenario, enclosingTags, featureBackground, ruleBackground);
            List<BuildProblem> problems = new ArrayList<>(tagProblems(scenario));
            List<BuildProblem> raised = errors.subList(errorsBefore, errors.size());
            problems.addAll(raised);
            raised.clear();
            if (problems.isEmpty()) {
                return built;
            }
            // what is wrong in one scenario fails it alone: the file's other scenarios still run
            problems.forEach(problem -> failing.add(problem.withKind(BuildProblem.Kind.FAILING)));
            String message = path + " cannot run: "
                    + String.join("; ", problems.stream().map(BuildProblem::text).toList());
            Middleware fails = execution -> {
                throw new AssertionError(message);
            };
            return new Container(built.descriptor(), 1, OnChildFailure.STOP, List.of(), List.of(fails), List.of(),
                    List.of());
        }

        /** The tag problems reported on the lines of {@code scenario}: its keyword, its tags and its Examples'. */
        private List<BuildProblem> tagProblems(Scenario scenario) {
            if (tagProblems.isEmpty()) {
                return List.of();
            }
            Set<Integer> lines = new LinkedHashSet<>();
            lines.add(scenario.line());
            scenario.tags().forEach(tag -> lines.add(tag.line()));
            ExampleRow origin = scenario.origin();
            if (origin != null) {
                lines.add(origin.outline().line());
                lines.add(origin.examples().line());
            }
            List<BuildProblem> problems = new ArrayList<>();
            for (int line : lines) {
                problems.addAll(tagProblems.getOrDefault(line, List.of()));
            }
            return problems;
        }

        private Container scenarioNode(Scenario scenario, List<Tag> enclosingTags,
                                       @Nullable Background featureBackground, @Nullable Background ruleBackground) {
            List<Tag> tags = concat(enclosingTags, scenario.tags());
            QueryTarget target = ModelQueryTarget.of(currentFeature(), rule, scenario);
            List<Node> children = new ArrayList<>();
            if (featureBackground != null) {
                steps(featureBackground.steps(), scenario, target, tags, children);
            }
            if (ruleBackground != null) {
                steps(ruleBackground.steps(), scenario, target, tags, children);
            }
            steps(scenario.steps(), scenario, target, tags, children);
            // an outline's row carries no tags of its own: the outline's and the Examples' constrain their nodes
            Container built = container(Descriptor.Kind.SCENARIO, scenario.name(), "scenario", scenario.line(),
                    scenario.column(), tags, scenario.origin() != null ? List.of() : scenario.tags(), target,
                    List.of(), policies(tags, scenario, target), OnChildFailure.STOP, children);
            List<Middleware> scenarioConfigurers = scenarioConfigurers(scenario.tags(), target);
            if (scenarioConfigurers.isEmpty()) {
                return built;
            }
            List<Middleware> arounds = new ArrayList<>(scenarioConfigurers);
            arounds.addAll(built.arounds());
            return new Container(built.descriptor(), built.parallelism(), built.onChildFailure(), built.policies(),
                    arounds, built.constraints(), built.children());
        }

        /** The constraints a node's own tags give it, in their order. */
        private List<Constraint> constraints(List<Tag> ownTags, int line) {
            List<Constraint> constraints = new ArrayList<>();
            for (Tag tag : ownTags) {
                TagDefinition definition = definition(tag);
                if (definition == null) {
                    continue;
                }
                try {
                    TagDefinition.Resource resource = definition.resource();
                    if (resource != null) {
                        constraints.add(lock(tag, definition.type(), resource, valueSyntax));
                    }
                    TagDefinition.Pool pool = definition.pool();
                    if (pool != null) {
                        Permit permit = permit(tag, definition.type(), pool, valueSyntax);
                        agree(permit, definition.type());
                        constraints.add(permit);
                    }
                } catch (IllegalArgumentException e) {
                    errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.TAG_CONSTRAINT_INVALID, path,
                            line, String.valueOf(e.getMessage())));
                }
            }
            return constraints;
        }

        /**
         * The policies of a scenario: one per tag in effect whose definition has a policy, made from the tag,
         * ordered by their {@code order}, then as the tags are. A tag that is not repeatable counts once, as the node
         * nearest the scenario writes it: a scenario's {@code @Retry} overrides its feature's. A tag value written as
         * a placeholder or expression is read when the policy runs, through the lifetime it runs in.
         */
        @SuppressWarnings("resource") // resolvers are borrowed from the execution's lifetime
        private List<Middleware> policies(List<Tag> tags, Scenario scenario, QueryTarget target) {
            record Ordered(int order, Middleware middleware) {}

            // the tags run from the feature's to the scenario's: a later one of a non-repeatable type replaces one
            Map<Object, Tag> inEffect = new LinkedHashMap<>();
            for (Tag tag : tags) {
                TagDefinition definition = definition(tag);
                if (definition == null || definition.policy() == null) {
                    continue;
                }
                Object key = definition.type().repeatable() ? new Object() : definition;
                inEffect.remove(key);
                inEffect.put(key, tag);
            }
            List<Ordered> policies = new ArrayList<>();
            for (Tag tag : inEffect.values()) {
                TagDefinition definition = Objects.requireNonNull(definition(tag));
                TagDefinition.Policy policy = Objects.requireNonNull(definition.policy());
                if (!bindings.matches(policy.filter(), target)) {
                    continue;
                }
                Middleware middleware;
                if (hasDynamicValues(tag, valueSyntax)) {
                    middleware = execution -> policy.factory()
                            .apply(resolved(tag, resolverOf(execution), valueSyntax))
                            .execute(execution);
                } else {
                    try {
                        middleware = Objects.requireNonNull(policy.factory().apply(tag),
                                "the policy of @" + definition.type().name());
                    } catch (RuntimeException e) {
                        errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.TAG_POLICY_FAILED, path,
                                tag.line() > 0 ? tag.line() : scenario.line(), String.valueOf(e.getMessage())));
                        continue;
                    }
                }
                policies.add(new Ordered(policy.order(), middleware));
            }
            policies.sort(Comparator.comparingInt(Ordered::order));
            return policies.stream().map(Ordered::middleware).toList();
        }

        /**
         * A container node.
         *
         * @param tags    its effective tags
         * @param ownTags the tags written on it, which give its constraints
         * @param target  what its arounds' filters are evaluated against, when it opens a scope
         * @param configurerTags the tags whose configurers run at this scope
         */
        private Container container(Descriptor.Kind kind, String name, @Nullable String scope, int line, int column,
                                    List<Tag> tags, List<Tag> ownTags, @Nullable QueryTarget target,
                                    List<Tag> configurerTags, List<Middleware> policies,
                                    OnChildFailure onChildFailure,
                                    List<Node> children) {
            List<Constraint> constraints = constraints(ownTags, line);
            List<Middleware> wrapping = new ArrayList<>();
            if (target != null && !configurerTags.isEmpty()) {
                wrapping.addAll(configurers(configurerTags, target));
            }
            if (scope != null && target != null) {
                List<AroundDefinition> matching = new ArrayList<>();
                for (AroundDefinition around : arounds) {
                    if (around.scope().equals(scope) && reaches(around.featurePackage(), featurePackage)
                            && bindings.matches(around.filter(), target)) {
                        matching.add(around);
                    }
                }
                matching.sort(Comparator.comparingInt(AroundDefinition::order));
                for (AroundDefinition around : matching) {
                    glue.addAll(around.glue());
                    wrapping.add(around.middleware());
                }
            }
            return new Container(descriptor(uniqueId(path + ":" + line), kind, name, scope, line, column, tags), 1,
                    onChildFailure, policies, wrapping, constraints, children);
        }

        /** The configurers of {@code tags} whose filter matches {@code target}, ordered outermost first. */
        private List<Middleware> configurers(List<Tag> tags, QueryTarget target) {
            return ordered(tagConfigurers(tags, target));
        }

        /** The tag and query-selected configurers of a scenario, ordered together, outermost first. */
        private List<Middleware> scenarioConfigurers(List<Tag> tags, QueryTarget target) {
            List<OrderedMiddleware> found = tagConfigurers(tags, target);
            for (ConfigurerDefinition definition : configurers) {
                if (bindings.matches(definition.filter(), target)) {
                    found.add(new OrderedMiddleware(definition.order(),
                            configuring(execution -> definition.factory().get())));
                }
            }
            return ordered(found);
        }

        /**
         * The configurers {@code tags} bind, whose filter matches {@code target}. A tag with a placeholder or
         * expression is resolved when the configurer runs, through the scope it configures, as a policy's is.
         */
        private List<OrderedMiddleware> tagConfigurers(List<Tag> tags, QueryTarget target) {
            List<OrderedMiddleware> found = new ArrayList<>();
            for (Tag tag : tags) {
                TagDefinition definition = definition(tag);
                if (definition == null) {
                    continue;
                }
                boolean dynamic = hasDynamicValues(tag, valueSyntax);
                for (TagDefinition.ConfigurerBinding binding : definition.configurers()) {
                    if (bindings.matches(binding.filter(), target)) {
                        found.add(new OrderedMiddleware(binding.order(), configuring(execution ->
                                binding.factory().apply(dynamic ? resolved(tag, resolverOf(execution), valueSyntax)
                                        : tag))));
                    }
                }
            }
            return found;
        }

        /** A configurer's middleware: it configures the scope, then lets the scope run. */
        private static Middleware configuring(Function<Execution, Configurer> configurer) {
            return execution -> {
                configurer.apply(execution).configure(new ExecutionConfigurationScope(execution));
                execution.proceed();
            };
        }

        @SuppressWarnings("resource") // borrowed from the engine, not opened here
        private static Resolver resolverOf(Execution execution) {
            Resolver resolver = execution.resolver();
            return resolver != null ? resolver : execution.lifetime().getInstance(Resolver.class);
        }

        private static List<Middleware> ordered(List<OrderedMiddleware> found) {
            found.sort(Comparator.comparingInt(OrderedMiddleware::order));
            return found.stream().map(OrderedMiddleware::middleware).toList();
        }

        /** A middleware with the order it runs in among its kind, lower outermost. */
        private record OrderedMiddleware(int order, Middleware middleware) {}

        /** Adds the leaves of {@code stepNodes}, run in {@code scenario}, their keywords continuing as Gherkin says. */
        private void steps(List<StepNode> stepNodes, Scenario scenario, QueryTarget target, List<Tag> tags,
                           List<Node> leaves) {
            StepKeyword effective = null;
            for (StepNode step : stepNodes) {
                StepKeyword keyword = step.keyword();
                if (keyword == StepKeyword.GIVEN || keyword == StepKeyword.WHEN || keyword == StepKeyword.THEN) {
                    effective = keyword;
                }
                StepKeyword passed = keyword == StepKeyword.AND || keyword == StepKeyword.BUT ? effective
                        : keyword == StepKeyword.STAR ? null : keyword;
                leaves.add(leaf(step, passed, scenario, target, tags));
            }
        }

        private Leaf leaf(StepNode step, @Nullable StepKeyword keyword, Scenario scenario, QueryTarget target,
                          List<Tag> tags) {
            String keywordText = step.rawKeyword() != null ? step.rawKeyword().strip() : step.keyword().getValue();
            String name = keywordText + " " + step.text();
            StepMatcher.Match match = match(step, keyword, target);
            Action action;
            if (match == null) {
                String message = unmatched(step, target, "").message();
                action = lifetime -> {
                    throw new PendingException(message);
                };
            } else {
                StepDefinition definition = Objects.requireNonNull(byId.get(match.stepType().id()),
                        match.stepType().id());
                glue.addAll(definition.glue());
                List<@Nullable String> raw = new ArrayList<>();
                for (StepMatcher.Argument argument : match.arguments()) {
                    raw.add(argument.valueIn(step.text()));
                }
                Object block = definition.type().argument() == StepType.Argument.NONE ? null
                        : block(step, definition);
                action = lifetime -> {
                    Resolver resolver = lifetime.getInstance(Resolver.class);
                    List<@Nullable String> values = new ArrayList<>(raw.size());
                    for (String value : raw) {
                        values.add(value == null ? null : resolver.text(value));
                    }
                    definition.action().run(lifetime, values, resolvedBlock(block, resolver));
                };
            }
            String id = uniqueId(path + ":" + step.line() + "@" + scenario.line());
            return new Leaf(descriptor(id, Descriptor.Kind.STEP, name, null, step.line(), step.column(), tags),
                    List.of(), List.of(), List.of(), action);
        }

        /**
         * The step definition {@code step} runs: the one its text matches, else, of several, the ones narrowed to its
         * scenario by {@code @Where} or tags over those that apply everywhere, then the one taking what follows the
         * step (a table, a DocString or nothing); {@code null} when none matches or binding fails.
         */
        private StepMatcher.@Nullable Match match(StepNode step, @Nullable StepKeyword keyword, QueryTarget target) {
            StepMatcher matcher = matcher(featurePackage);
            StepMatcher.Resolution resolution = matcher.resolve(keyword, step.text(), 0, false, applies(target));
            List<StepMatcher.Match> matches = resolution.matches();
            if (matches.isEmpty()) {
                // a checked file had its unmatched steps told of as editors tell them
                if (checked) {
                    return null;
                }
                List<StepMatcher.Match> filteredOut = matcher.resolve(keyword, step.text(), 0, false,
                        stepType -> true).matches();
                if (!filteredOut.isEmpty()) {
                    Map<String, List<String>> lists = Map.of(
                            "definitions", filteredOut.stream().map(candidate -> candidate.stepType().id()).toList(),
                            "filters", filteredOut.stream().map(candidate -> candidate.stepType().where()).toList());
                    warnings.add(BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_FILTERED_OUT, path,
                            step.line(), Problem.STEP_FILTERED_OUT.message(Map.of("text", step.text()), lists)
                                    + "; it runs as pending", Map.of("text", step.text()), lists));
                } else {
                    warnings.add(unmatched(step, target, "; it runs as pending"));
                }
                return null;
            }
            matches = StepMatcher.specialized(matches, stepType ->
                    !Objects.requireNonNull(byId.get(stepType.id())).filter().equals(GlueFilter.NONE));
            StepMatcher.Match match = matches.get(0);
            if (matches.size() > 1) {
                StepType.Argument found = step.dataTable() != null ? StepType.Argument.DATA_TABLE
                        : step.docString() != null ? StepType.Argument.DOC_STRING : StepType.Argument.NONE;
                List<StepMatcher.Match> taking = matches.stream()
                        .filter(candidate -> candidate.stepType().argument() == found
                                || (candidate.stepType().argument() == StepType.Argument.ANY
                                && found != StepType.Argument.NONE))
                        .toList();
                if (taking.size() != 1) {
                    List<String> patterns = matches.stream().map(candidate -> candidate.stepType().pattern()).toList();
                    errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, Problem.STEP_AMBIGUOUS, path, step.line(),
                            "step '" + step.text() + "' matches more than one step definition: "
                                    + String.join(", ", patterns),
                            Map.of("text", step.text()),
                            Map.of("definitions", matches.stream().map(candidate -> candidate.stepType().id())
                                    .toList(), "patterns", patterns)));
                    return null;
                }
                match = taking.get(0);
            }
            if (resolution.otherKeyword() && keyword != null && !checked) {
                Map<String, String> arguments = StepProblems.keywordMismatch(step.text(), match.stepType(), keyword);
                warnings.add(BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_KEYWORD_MISMATCH, path,
                        step.line(), Problem.STEP_KEYWORD_MISMATCH.message(arguments) + "; it runs with it",
                        arguments, Map.of()));
            }
            return match;
        }

        /** Whether a step definition's {@code @Where} and tags take {@code target}. */
        private Predicate<StepType> applies(QueryTarget target) {
            return stepType -> bindings.matches(Objects.requireNonNull(byId.get(stepType.id())).filter(), target);
        }

        /**
         * Why {@code step} matches no definition, worded and coded as editors word and code it: the first value that
         * the parameter types of a definition it nearly matches reject (naming all of them), or that none matches.
         */
        private BuildProblem unmatched(StepNode step, QueryTarget target, String then) {
            List<StepMatcher.NearMiss> nearMisses =
                    matcher(featurePackage).nearMisses(step.text(), 0, applies(target));
            if (nearMisses.isEmpty()) {
                Map<String, String> arguments = Map.of("text", step.text());
                return BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_UNIMPLEMENTED, path, step.line(),
                        Problem.STEP_UNIMPLEMENTED.message(arguments) + then, arguments, Map.of());
            }
            List<String> rejected = new ArrayList<>();
            StepProblems.Arguments first = null;
            for (StepMatcher.Rejected value : nearMisses.get(0).rejected()) {
                StepProblems.Arguments arguments = StepProblems.invalidValue(step.text(),
                        nearMisses.get(0).stepType(), value);
                rejected.add(arguments.message(Problem.STEP_ARGUMENT_INVALID));
                if (first == null) {
                    first = arguments;
                }
            }
            Objects.requireNonNull(first, "a near miss rejects a value");
            return BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_ARGUMENT_INVALID, path, step.line(),
                    String.join("; ", rejected) + then, first.texts(), first.lists());
        }

        /** The table or DocString {@code step} passes {@code definition}, or {@code null} when incompatible. */
        private @Nullable Object block(StepNode step, StepDefinition definition) {
            DataTable table = step.dataTable();
            DocString docString = step.docString();
            StepType.Argument argument = definition.type().argument();
            if (table != null && (argument == StepType.Argument.DATA_TABLE || argument == StepType.Argument.ANY)) {
                return table;
            }
            if (docString != null && (argument == StepType.Argument.DOC_STRING
                    || argument == StepType.Argument.ANY)) {
                List<String> types = definition.docStringTypes();
                String contentType = docString.contentType() == null ? ""
                        : docString.contentType().strip().toLowerCase(Locale.ROOT);
                if (types != null && !types.contains(contentType)) {
                    errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.DOCSTRING_TYPE_UNCONVERTED, path,
                            step.line(), "step '" + step.text() + "' gives a DocString of type '"
                                    + Objects.requireNonNullElse(docString.contentType(), "") + "', which no "
                                    + "@DocStringType of its definition converts"));
                    return null;
                }
                return docString;
            }
            String expected = switch (argument) {
                case DATA_TABLE -> "table";
                case DOC_STRING -> "docString";
                case NONE -> "none";
                case ANY -> "any";
            };
            errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, Problem.STEP_ARGUMENT_MISMATCH, path, step.line(),
                    "step '" + step.text() + "' needs " + (argument == StepType.Argument.DATA_TABLE ? "a table"
                            : argument == StepType.Argument.DOC_STRING ? "a DocString" : "a table or a DocString"),
                    Map.of("pattern", definition.type().pattern(), "expected", expected,
                            "found", table != null ? "table" : docString != null ? "docString" : "none"),
                    Map.of()));
            return null;
        }

        private Descriptor descriptor(String id, Descriptor.Kind kind, String name, @Nullable String scope, int line,
                                      int column, List<Tag> tags) {
            Location location = line > 0 ? new Location(line, Math.max(column, 0)) : Location.UNKNOWN;
            return new Descriptor(id, kind, name, scope, uri, location, tags);
        }

        private Feature currentFeature() {
            return Objects.requireNonNull(feature, "a node outside a feature");
        }

        private String uniqueId(String base) {
            int seen = idCounts.merge(base, 1, Integer::sum);
            return seen == 1 ? base : base + "#" + seen;
        }
    }

    /** A table's cells or a DocString's body, their placeholders and expressions resolved. */
    private static @Nullable Object resolvedBlock(@Nullable Object block, Resolver resolver) {
        return switch (block) {
            case null -> null;
            case DataTable table -> {
                List<List<String>> rows = new ArrayList<>(table.rows().size());
                for (List<String> row : table.rows()) {
                    rows.add(row.stream().map(resolver::text).toList());
                }
                yield DataTable.of(rows);
            }
            case DocString docString -> new DocString(docString.contentType(), resolver.text(docString.content()),
                    docString.delimiter(), docString.line());
            default -> block;
        };
    }

    /** Whether a value of {@code tag} is written as a placeholder or expression, read when its policy runs. */
    private static boolean hasDynamicValues(Tag tag, ValueSyntax valueSyntax) {
        return tag.attributes().values().stream().anyMatch(value -> dynamic(value, valueSyntax));
    }

    private static boolean dynamic(Object value, ValueSyntax valueSyntax) {
        return switch (value) {
            case String text -> !valueSyntax.find(text).isEmpty();
            case List<?> list -> list.stream().anyMatch(item -> item != null && dynamic(item, valueSyntax));
            case Map<?, ?> map -> map.values().stream().anyMatch(item -> item != null && dynamic(item, valueSyntax));
            default -> false;
        };
    }

    /** {@code tag} with the values written as placeholders or expressions read through {@code resolver}. */
    private static Tag resolved(Tag tag, Resolver resolver, ValueSyntax valueSyntax) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        tag.attributes().forEach((name, value) -> attributes.put(name, resolvedValue(value, resolver, valueSyntax)));
        return new Tag(tag.name(), attributes, tag.line(), tag.column());
    }

    private static Object resolvedValue(Object value, Resolver resolver, ValueSyntax valueSyntax) {
        return switch (value) {
            case String text when !valueSyntax.find(text).isEmpty() ->
                    Objects.requireNonNull(resolver.value(text), text);
            case List<?> list -> list.stream()
                    .map(item -> resolvedValue(Objects.requireNonNull(item), resolver, valueSyntax))
                    .toList();
            case Map<?, ?> map -> {
                Map<String, Object> resolved = new LinkedHashMap<>();
                map.forEach((key, item) -> resolved.put(String.valueOf(key),
                        resolvedValue(Objects.requireNonNull(item), resolver, valueSyntax)));
                yield resolved;
            }
            default -> value;
        };
    }

    private static List<Tag> concat(List<Tag> first, List<Tag> second) {
        List<Tag> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    /** A rule, as filters see it: its feature, itself, and their tags. */
    private record RuleTarget(Feature feature, Rule evaluated, List<Tag> tags) implements QueryTarget {

        @Override
        public Optional<Rule> rule() {
            return Optional.of(evaluated);
        }

        @Override
        public Optional<Scenario> scenario() {
            return Optional.empty();
        }
    }
}
