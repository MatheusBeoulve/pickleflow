package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The glue a {@link io.github.pickleflow.platform.tree.TreeBuilder} builds trees of: its step, parameter type, around,
 * configurer and tag definitions, the step matchers each feature package sees, and the pools the files built name.
 */
public final class Definitions {

    /** The scope of the arounds wrapping each step: a scope no node opens a lifetime of. */
    static final String STEP_SCOPE = "step";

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
     * @param configurers    query-selected configurers, outside tag definitions
     */
    public Definitions(List<StepDefinition> steps, List<ParameterTypeDefinition> parameterTypes,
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
