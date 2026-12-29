package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Attributed;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.tree.BuildProblem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What wraps a file's nodes: the policies the tags in effect give a scenario, the glue arounds of each scope and the
 * configurers of tags and queries, each made once for the file.
 */
final class Wrappers {

    private final Definitions definitions;
    private final List<AroundDefinition> arounds;
    private final List<ConfigurerDefinition> configurers;
    private final String path;
    private final String featurePackage;
    private final Set<Class<?>> glue;
    private final List<BuildProblem> errors;
    private final BindingResolver bindings;

    Wrappers(Definitions definitions, FileBuild file) {
        this.definitions = definitions;
        this.arounds = definitions.arounds;
        this.configurers = definitions.configurers;
        this.path = file.path;
        this.featurePackage = file.featurePackage;
        this.glue = file.glue;
        this.errors = file.errors;
        this.bindings = file.bindings;
    }

    /**
     * The policies of a scenario: one per tag in effect whose definition has a policy, made from the tag,
     * ordered by their {@code order}, then as the tags are. A tag that is not repeatable counts once, as the node
     * nearest the scenario writes it: a scenario's {@code @Retry} overrides its feature's.
     */
    List<Policy> policies(List<Tag> tags, Scenario scenario, QueryTarget target) {
        record Ordered(int order, Policy policy) {}

        // the tags run from the feature's to the scenario's: a later one of a non-repeatable type replaces one
        Map<Object, Tag> inEffect = new LinkedHashMap<>();
        for (Tag tag : tags) {
            TagDefinition definition = definitions.definition(tag);
            if (definition == null || definition.policy() == null) {
                continue;
            }
            Object key = definition.type().repeatable() ? new Object() : definition;
            inEffect.remove(key);
            inEffect.put(key, tag);
        }
        List<Ordered> policies = new ArrayList<>();
        for (Tag tag : inEffect.values()) {
            TagDefinition definition = Objects.requireNonNull(definitions.definition(tag));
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
     * The glue arounds of {@code scope} whose filter selects {@code target}, outermost first, their glue added to
     * what the run makes.
     */
    List<Around> glueArounds(String scope, QueryTarget target) {
        List<AroundDefinition> matching = new ArrayList<>();
        for (AroundDefinition around : arounds) {
            if (around.scope().equals(scope) && Definitions.reaches(around.featurePackage(), featurePackage)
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
    List<Around> configurers(List<Tag> tags, QueryTarget target, int line) {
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
    List<Around> scenarioConfigurers(List<Tag> tags, List<Tag> enclosingTags, QueryTarget target,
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
                            ExecutionConfigurationScope.middleware(() -> configurer)),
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
            TagDefinition definition = definitions.definition(tag);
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
                                ExecutionConfigurationScope.middleware(() -> configurer)),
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
}
