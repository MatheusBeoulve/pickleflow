package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.Outlines;
import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.ExampleRow;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.MetaTagException;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.StepProblems;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Attributed;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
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
import java.util.function.Predicate;

/**
 * Builds the execution tree of feature files from the glue of their compilation, as the runtime does when a run starts
 * and the indexer does to report, when building, what would not run.
 *
 * <p>A feature, rule and scenario open the lifetimes of the scopes {@code feature}, {@code rule} and {@code scenario};
 * an outline holds one container per Examples table, which holds one scenario per row; a background's steps run first
 * in each scenario of its feature or rule that has steps, and a scenario without steps, running nothing, has no
 * arounds or configurers either. A step runs the step definition it matches with its captured
 * values, table and DocString as written; a step no definition matches is pending. A node's
 * own tags give its constraints; the tags in effect in a scenario its policies; the arounds of a scope wrap the
 * lifetimes of that scope their filter matches, and those of {@code step} each step of a scenario their filter
 * matches, in the scenario's lifetime.</p>
 *
 * <p>A builder remembers the size each pool was first given, across the files it builds, so that every tag naming a
 * pool gives it one size.</p>
 */
public final class TreeBuilder {

    /** The scope of the arounds wrapping each step: a scope no node opens a lifetime of. */
    private static final String STEP_SCOPE = "step";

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
    private final Map<String, StepMatcher> matchers = new ConcurrentHashMap<>();
    private final boolean hasPackageGlue;
    private volatile @Nullable StepMatcher globalMatcher;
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
        this(steps, parameterTypes, arounds, tags, List.of());
    }

    /**
     * @param steps          the step definitions
     * @param parameterTypes the parameter types their patterns may name
     * @param arounds        the arounds; those of the run's scope are left to the run
     * @param tags           the tags that constrain or give policies
     * @param configurers    query-selected configurers, outside tag definitions
     */
    public TreeBuilder(List<StepDefinition> steps, List<ParameterTypeDefinition> parameterTypes,
                       List<AroundDefinition> arounds, List<TagDefinition> tags,
                       List<ConfigurerDefinition> configurers) {
        this.steps = List.copyOf(steps);
        for (StepDefinition step : this.steps) {
            byId.putIfAbsent(step.type().id(), step);
        }
        this.parameterTypes = List.copyOf(parameterTypes);
        this.hasPackageGlue = this.steps.stream().anyMatch(step -> step.featurePackage() != null)
                || this.parameterTypes.stream().anyMatch(type -> type.featurePackage() != null);
        this.arounds = arounds.stream().filter(around -> !around.scope().equals("run")).toList();
        this.configurers = List.copyOf(configurers);
        for (TagDefinition tag : tags) {
            for (String name : tag.type().names()) {
                this.tags.putIfAbsent(key(name), tag);
            }
        }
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

    /**
     * Returns the compiled {@link StepMatcher} for the features of {@code featurePackage}, caching and reusing one
     * matcher across all packages when no step or parameter type has package visibility.
     *
     * @param featurePackage package of the feature file being checked or built
     * @return the step matcher for the definitions and parameter types reaching {@code featurePackage}
     */
    public StepMatcher matcher(String featurePackage) {
        if (!hasPackageGlue) {
            StepMatcher shared = globalMatcher;
            if (shared == null) {
                shared = compileMatcher(featurePackage);
                globalMatcher = shared;
            }
            return shared;
        }
        return matchers.computeIfAbsent(featurePackage, this::compileMatcher);
    }

    private StepMatcher compileMatcher(String featurePackage) {
        Map<String, ParameterTypeSchema> schemas = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            schemas.put(builtIn.placeholder(), builtIn);
        }
        for (ParameterTypeDefinition definition : parameterTypes) {
            if (reaches(definition.featurePackage(), featurePackage)) {
                schemas.put(definition.schema().placeholder(), definition.schema());
            }
        }
        List<StepType> types = steps.stream()
                .filter(step -> reaches(step.featurePackage(), featurePackage))
                .map(StepDefinition::type)
                .toList();
        return StepMatcher.of(types, List.copyOf(schemas.values()));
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
        /** Each tag's values, by the tag as written, read once for the file's constraints. */
        private final Map<Tag, Map<String, Object>> tagValues = new HashMap<>();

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
                    source(feature.rawKeyword(), "Feature", feature.description(), feature.tags(),
                            feature.background()),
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
            return container(Descriptor.Kind.RULE, rule.name(), "rule", rule.line(), rule.column(),
                    source(rule.rawKeyword(), "Rule", rule.description(), rule.tags(), rule.background()),
                    tags, rule.tags(), new RuleTarget(currentFeature(), rule, tags), rule.tags(), List.of(),
                    OnChildFailure.CONTINUE, children);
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
                        examples.column(), source(examples.rawKeyword(), "Examples", examples.description(),
                        examples.tags()), concat(outlineTags, examples.tags()), examples.tags(), null, List.of(),
                        List.of(), OnChildFailure.CONTINUE, scenarios));
            }
            return container(Descriptor.Kind.OUTLINE, scenario.name(), null, scenario.line(), scenario.column(),
                    source(scenario.rawKeyword(), scenario.keyword(), scenario.description(), scenario.tags()),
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
            return new Container(built.descriptor(), 1, OnChildFailure.STOP, List.of(),
                    List.of(new Around("build problems", Around.Kind.AROUND, fails)), List.of(), List.of());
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
            boolean hasSteps = !scenario.steps().isEmpty();
            List<Node> children = new ArrayList<>();
            if (hasSteps) {
                List<Around> stepArounds = glueArounds(STEP_SCOPE, target);
                if (featureBackground != null) {
                    steps(featureBackground.steps(), true, scenario, target, tags, stepArounds, children);
                }
                if (ruleBackground != null) {
                    steps(ruleBackground.steps(), true, scenario, target, tags, stepArounds, children);
                }
                steps(scenario.steps(), false, scenario, target, tags, stepArounds, children);
            }
            Descriptor.Source source = new Descriptor.Source(keyword(scenario.rawKeyword(), scenario.keyword()),
                    scenario.description(), scenario.origin() != null ? List.of() : scenario.tags(), null, null, false,
                    null);
            // an outline's row carries no tags of its own: the outline's and the Examples' constrain their nodes
            // a scenario without steps runs nothing: no around or configurer wraps it, as Cucumber runs no hook for
            // it; configurers are still made, so what is wrong with them is told whatever the scenario holds
            List<Tag> ownTags = scenario.origin() != null ? List.of() : scenario.tags();
            Container built = container(Descriptor.Kind.SCENARIO, scenario.name(), hasSteps ? "scenario" : null,
                    scenario.line(), scenario.column(), source, tags, ownTags, target, List.of(),
                    policies(tags, scenario, target), OnChildFailure.STOP, children);
            List<Around> scenarioConfigurers = scenarioConfigurers(scenario.tags(), enclosingTags, target,
                    scenario.line());
            if (!hasSteps) {
                return new Container(descriptor(built.descriptor().id(), Descriptor.Kind.SCENARIO, scenario.name(),
                        "scenario", scenario.line(), scenario.column(), tags, source, null), built.parallelism(),
                        built.onChildFailure(), built.policies(), List.of(), built.constraints(), built.children());
            }
            if (scenarioConfigurers.isEmpty()) {
                return built;
            }
            List<Around> arounds = new ArrayList<>(scenarioConfigurers);
            arounds.addAll(built.arounds());
            return new Container(built.descriptor(), built.parallelism(), built.onChildFailure(), built.policies(),
                    arounds, built.constraints(), built.children());
        }

        private Lock lock(Tag tag, TagType type, TagDefinition.Resource resource) {
            String name = resource.name();
            if (name.isEmpty()) {
                name = text(constant(tag, type, "value"));
            }
            if (name.isBlank()) {
                throw new IllegalArgumentException("@" + type.name() + " names no shared resource: give "
                        + "@SharedResource a value, or the tag a value");
            }
            String access = resource.accessAttribute().isEmpty() ? resource.access().name()
                    : text(constant(tag, type, resource.accessAttribute())).toUpperCase(Locale.ROOT);
            try {
                return new Lock(name, Lock.Access.valueOf(access));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("@" + type.name() + " gives the access '" + access
                        + "', not READ or WRITE", e);
            }
        }

        private Permit permit(Tag tag, TagType type, TagDefinition.Pool pool) {
            String name = pool.name();
            if (name.isEmpty() && type.attribute("value").isPresent()) {
                name = text(constant(tag, type, "value"));
            }
            if (name.isBlank()) {
                name = type.name();
            }
            return new Permit(name, pool.size());
        }

        /** The value {@code tag} gives {@code attribute}, else its default. */
        private @Nullable Object constant(Tag tag, TagType type, String attribute) {
            Object value = values(tag, type).get(attribute);
            if (value == null) {
                value = type.attribute(attribute).map(TagAttribute::defaultValue).orElse(null);
            }
            return value;
        }

        /** The values {@code tag} gives, read once: a tag's values are as written, so every use sees the same. */
        private Map<String, Object> values(Tag tag, TagType type) {
            Map<String, Object> read = tagValues.get(tag);
            if (read == null) {
                try {
                    read = TagValues.values(type, tag);
                } catch (MetaTagException e) {
                    throw new IllegalArgumentException(e.getMessage(), e);
                }
                tagValues.put(tag, read);
            }
            return read;
        }

        private static String text(@Nullable Object value) {
            return value == null ? "" : String.valueOf(value);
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
                        constraints.add(lock(tag, definition.type(), resource));
                    }
                    TagDefinition.Pool pool = definition.pool();
                    if (pool != null) {
                        Permit permit = permit(tag, definition.type(), pool);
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
         * nearest the scenario writes it: a scenario's {@code @Retry} overrides its feature's.
         */
        private List<Policy> policies(List<Tag> tags, Scenario scenario, QueryTarget target) {
            record Ordered(int order, Policy policy) {}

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
                Policy made;
                try {
                    Middleware middleware = Objects.requireNonNull(policy.factory().apply(tag),
                            "the policy of @" + definition.type().name());
                    made = new Policy("@" + definition.type().name(),
                            middleware instanceof Attributed attributed ? attributed.attributes() : Map.of(),
                            middleware);
                } catch (RuntimeException e) {
                    errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.TAG_POLICY_FAILED, path,
                            tag.line() > 0 ? tag.line() : scenario.line(), String.valueOf(e.getMessage())));
                    continue;
                }
                policies.add(new Ordered(policy.order(), made));
            }
            policies.sort(Comparator.comparingInt(Ordered::order));
            return policies.stream().map(Ordered::policy).toList();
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
                                    Descriptor.Source source, List<Tag> tags, List<Tag> ownTags, @Nullable QueryTarget target,
                                    List<Tag> configurerTags, List<Policy> policies,
                                    OnChildFailure onChildFailure,
                                    List<Node> children) {
            List<Constraint> constraints = constraints(ownTags, line);
            List<Around> wrapping = new ArrayList<>();
            if (target != null && !configurerTags.isEmpty()) {
                wrapping.addAll(configurers(configurerTags, target, line));
            }
            if (scope != null && target != null) {
                wrapping.addAll(glueArounds(scope, target));
            }
            return new Container(descriptor(uniqueId(path + ":" + line), kind, name, scope, line, column, tags, source,
                    null), 1,
                    onChildFailure, policies, wrapping, constraints, children);
        }

        /**
         * The glue arounds of {@code scope} whose filter selects {@code target}, outermost first, their glue added to
         * what the run makes.
         */
        private List<Around> glueArounds(String scope, QueryTarget target) {
            List<AroundDefinition> matching = new ArrayList<>();
            for (AroundDefinition around : arounds) {
                if (around.scope().equals(scope) && reaches(around.featurePackage(), featurePackage)
                        && bindings.matches(around.filter(), target)) {
                    matching.add(around);
                }
            }
            // a hook running after what it wraps wraps the others of its scope, so it runs whatever they do, as
            // Cucumber runs its after hooks
            matching.sort(Comparator.comparing((AroundDefinition around) -> around.phase() != Around.Phase.AFTER)
                    .thenComparingInt(AroundDefinition::order));
            List<Around> wrapping = new ArrayList<>();
            for (AroundDefinition around : matching) {
                glue.addAll(around.glue());
                wrapping.add(new Around(aroundName(around), Around.Kind.AROUND, around.phase(), around.location(),
                        around.middleware()));
            }
            return wrapping;
        }

        /**
         * What reports call a glue around: the query that selects it, as one tag query, such as {@code @fraud-check},
         * or its glue method when no query does.
         */
        private static String aroundName(AroundDefinition around) {
            GlueFilter filter = around.filter();
            List<String> queries = filter.queries().stream().map(String::strip).filter(q -> !q.isEmpty()).toList();
            if (queries.size() == 1 && filter.conditions().isEmpty()) {
                return queries.get(0); // as written: one query needs no parentheses
            }
            String where = GlueExports.where(filter);
            return where.isEmpty() ? around.name() : where;
        }

        /**
         * The configurers of {@code tags} whose filter matches {@code target}, ordered outermost first, but for those
         * giving a context: a feature's or a rule's tag gives each of its scenarios their own, under the scenario's
         * one-context rule.
         */
        private List<Around> configurers(List<Tag> tags, QueryTarget target, int line) {
            List<OrderedAround> found = tagConfigurers(tags, target, line, true);
            found.removeIf(OrderedAround::context);
            return ordered(found);
        }

        /**
         * The tag and query-selected configurers of a scenario, ordered together, outermost first, with the contexts
         * the tags of its feature and rule give. A query-selected one is made now too, as a tag's is: one serves every
         * attempt of the scenario, and one that cannot be made is an error of the build.
         *
         * @param tags          the tags written on the scenario, its outline's and Examples' included
         * @param enclosingTags the tags of its feature and rule, whose contexts it runs in as in its own
         */
        private List<Around> scenarioConfigurers(List<Tag> tags, List<Tag> enclosingTags, QueryTarget target,
                                                 int line) {
            List<OrderedAround> found = tagConfigurers(tags, target, line, true);
            // the feature or rule reported one that cannot be made
            tagConfigurers(enclosingTags, target, line, false).stream().filter(OrderedAround::context)
                    .forEach(found::add);
            for (ConfigurerDefinition definition : configurers) {
                if (!bindings.matches(definition.filter(), target)) {
                    continue;
                }
                Configurer configurer;
                try {
                    configurer = Objects.requireNonNull(definition.factory().get(), "the configurer");
                } catch (RuntimeException e) {
                    errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.CONFIGURER_FAILED, path, line,
                            String.valueOf(e.getMessage())));
                    continue;
                }
                found.add(new OrderedAround(definition.order(),
                        new Around(configurerName(configurer), Around.Kind.CONFIGURER,
                                Configuring.middleware(() -> configurer)),
                        configurer instanceof ContextConfigurer, !definition.filter().equals(GlueFilter.NONE)));
            }
            return ordered(oneContext(found, line));
        }

        /**
         * {@code found} with the one context configurer the scenario runs with: one narrowed to it, by a tag or a
         * filter, over those that apply everywhere. Two narrowed ones, or two that apply everywhere, are an error of
         * the build, as two step definitions matching one step are.
         */
        private List<OrderedAround> oneContext(List<OrderedAround> found, int line) {
            List<OrderedAround> contexts = found.stream().filter(OrderedAround::context).toList();
            if (contexts.size() < 2) {
                return found;
            }
            List<OrderedAround> narrowed = contexts.stream().filter(OrderedAround::narrowed).toList();
            List<OrderedAround> chosen = narrowed.isEmpty() ? contexts : narrowed;
            if (chosen.size() > 1) {
                errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.CONTEXT_CONFIGURER_AMBIGUOUS, path,
                        line, "the scenario gets its context from one configurer, and " + chosen.size()
                                + (narrowed.isEmpty() ? " apply to every scenario: " : " are narrowed to it: ")
                                + String.join(", ", chosen.stream().map(context -> context.around().name()).toList())));
                return found;
            }
            List<OrderedAround> kept = new ArrayList<>(found);
            kept.removeIf(around -> around.context() && !around.equals(chosen.get(0)));
            return kept;
        }

        /**
         * The configurers {@code tags} bind, whose filter matches {@code target}, each made now from its tag: a tag's
         * values are as written, so one configurer serves every attempt of its scope. One that cannot be made is
         * an error of the build, as a policy's is, when {@code report}.
         */
        private List<OrderedAround> tagConfigurers(List<Tag> tags, QueryTarget target, int line, boolean report) {
            List<OrderedAround> found = new ArrayList<>();
            for (Tag tag : tags) {
                TagDefinition definition = definition(tag);
                if (definition == null) {
                    continue;
                }
                for (TagDefinition.ConfigurerBinding binding : definition.configurers()) {
                    if (!bindings.matches(binding.filter(), target)) {
                        continue;
                    }
                    Configurer configurer;
                    try {
                        configurer = Objects.requireNonNull(binding.factory().apply(tag),
                                "the configurer of @" + definition.type().name());
                    } catch (RuntimeException e) {
                        if (report) {
                            errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.TAG_CONFIGURER_FAILED,
                                    path, tag.line() > 0 ? tag.line() : line, String.valueOf(e.getMessage())));
                        }
                        continue;
                    }
                    found.add(new OrderedAround(binding.order(),
                            new Around("@" + definition.type().name(), Around.Kind.CONFIGURER,
                                    Configuring.middleware(() -> configurer)),
                            configurer instanceof ContextConfigurer, true));
                }
            }
            return found;
        }

        /** What reports call a query-selected configurer: its class, by its full name when it has no simple one. */
        private static String configurerName(Configurer configurer) {
            String simple = configurer.getClass().getSimpleName();
            return simple.isBlank() ? configurer.getClass().getName() : simple;
        }

        private static List<Around> ordered(List<OrderedAround> found) {
            found.sort(Comparator.comparingInt(OrderedAround::order));
            return found.stream().map(OrderedAround::around).toList();
        }

        /**
         * An around with the order it runs in among its kind, lower outermost; whether it gives the scenario its
         * context, and whether it is narrowed to it, by a tag or a filter.
         */
        private record OrderedAround(int order, Around around, boolean context, boolean narrowed) {}

        /** Adds the leaves of {@code stepNodes}, run in {@code scenario}, their keywords continuing as Gherkin says. */
        private void steps(List<StepNode> stepNodes, boolean background, Scenario scenario, QueryTarget target,
                           List<Tag> tags, List<Around> stepArounds, List<Node> leaves) {
            StepKeyword effective = null;
            for (StepNode step : stepNodes) {
                StepKeyword keyword = step.keyword();
                if (keyword == StepKeyword.GIVEN || keyword == StepKeyword.WHEN || keyword == StepKeyword.THEN) {
                    effective = keyword;
                }
                StepKeyword passed = keyword == StepKeyword.AND || keyword == StepKeyword.BUT ? effective
                        : keyword == StepKeyword.STAR ? null : keyword;
                leaves.add(leaf(step, passed, background, scenario, target, tags, stepArounds));
            }
        }

        private Leaf leaf(StepNode step, @Nullable StepKeyword keyword, boolean background, Scenario scenario,
                          QueryTarget target, List<Tag> tags, List<Around> stepArounds) {
            String keywordText = step.rawKeyword() != null ? step.rawKeyword().strip() : step.keyword().getValue();
            String name = keywordText + " " + step.text();
            StepMatcher.Match match = match(step, keyword, target);
            Action action;
            Descriptor.Match matched = null;
            if (match == null) {
                String message = unmatched(step, target, "").message();
                action = lifetime -> {
                    throw new PendingException(message);
                };
            } else {
                StepDefinition definition = Objects.requireNonNull(byId.get(match.stepType().id()),
                        match.stepType().id());
                glue.addAll(definition.glue());
                List<@Nullable String> values = new ArrayList<>();
                List<Descriptor.Argument> took = new ArrayList<>();
                for (StepMatcher.Argument argument : match.arguments()) {
                    values.add(argument.valueIn(step.text()));
                    StepMatcher.Span text = argument.text();
                    took.add(text == null ? new Descriptor.Argument(null, -1)
                            : new Descriptor.Argument(step.text().substring(text.offset(), text.end()), text.offset()));
                }
                matched = new Descriptor.Match(definition.location(), took);
                List<@Nullable String> captured = Collections.unmodifiableList(values);
                Object block = definition.type().argument() == StepType.Argument.NONE ? null
                        : block(step, definition);
                action = lifetime -> definition.action().run(lifetime, captured, block);
            }
            String id = uniqueId(path + ":" + step.line() + "@" + scenario.line());
            // a step opens no scope: its arounds, selected by its scenario, run in the scenario's lifetime
            Descriptor.Source source = new Descriptor.Source(keywordText, "", List.of(), step.docString(), step.dataTable(),
                    background, null);
            return new Leaf(descriptor(id, Descriptor.Kind.STEP, name, null, step.line(), step.column(), tags, source,
                    matched), List.of(), stepArounds, List.of(), action);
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
                                      int column, List<Tag> tags, Descriptor.Source source,
                                      Descriptor.@Nullable Match match) {
            Location location = line > 0 ? new Location(line, Math.max(column, 0)) : Location.UNKNOWN;
            return new Descriptor(id, kind, name, scope, uri, location, tags, source, match);
        }

        /** How an element is written: its keyword as written, else its canonical one, and its description. */
        private static Descriptor.Source source(@Nullable String rawKeyword, String keyword, String description,
                                                List<Tag> tags) {
            return source(rawKeyword, keyword, description, tags, null);
        }

        private static Descriptor.Source source(@Nullable String rawKeyword, String keyword, String description,
                                                List<Tag> tags, @Nullable Background background) {
            Descriptor.Heading heading = background == null ? null
                    : new Descriptor.Heading(keyword(background.rawKeyword(), "Background"), background.name(),
                            background.description(), background.line());
            return new Descriptor.Source(keyword(rawKeyword, keyword), description, tags, null, null, false, heading);
        }

        private static String keyword(@Nullable String rawKeyword, String keyword) {
            return rawKeyword != null && !rawKeyword.isBlank() ? rawKeyword.strip() : keyword;
        }

        private Feature currentFeature() {
            return Objects.requireNonNull(feature, "a node outside a feature");
        }

        private String uniqueId(String base) {
            int seen = idCounts.merge(base, 1, Integer::sum);
            return seen == 1 ? base : base + "#" + seen;
        }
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
