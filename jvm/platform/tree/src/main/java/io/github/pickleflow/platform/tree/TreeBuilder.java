package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
    static final String STEP_SCOPE = "step";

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
    final Map<String, StepDefinition> byId = new HashMap<>();
    private final List<ParameterTypeDefinition> parameterTypes;
    final List<AroundDefinition> arounds;
    final List<ConfigurerDefinition> configurers;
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
        FileBuild file = new FileBuild(this, path, uri, FeaturePaths.packageOf(path), checked, tagProblems);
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

    static boolean reaches(@Nullable String gluePackage, String featurePackage) {
        return gluePackage == null || gluePackage.equals(featurePackage);
    }

    @Nullable TagDefinition definition(Tag tag) {
        return tags.get(key(tag.name()));
    }

    private static String key(String name) {
        return (name.startsWith("@") ? name.substring(1) : name).toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------------------------------------
    // Constraints
    // ------------------------------------------------------------------------------------------------

    /** Checks every tag naming a pool gives it one size, which the engine requires of a run. */
    void agree(Permit permit, TagType type) {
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

    static List<Tag> concat(List<Tag> first, List<Tag> second) {
        List<Tag> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    /** A rule, as filters see it: its feature, itself, and their tags. */
    record RuleTarget(Feature feature, Rule evaluated, List<Tag> tags) implements QueryTarget {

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
