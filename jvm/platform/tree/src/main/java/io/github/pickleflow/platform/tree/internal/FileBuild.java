package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.Outlines;
import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.ExampleRow;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.tree.BuildProblem;
import io.github.pickleflow.platform.tree.TreeBuilder;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The build of one file, for a {@link TreeBuilder}: its nodes, the glue they run on and what is wrong in it. */
public final class FileBuild {

    final String path;
    private final URI uri;
    final String featurePackage;
    final boolean checked;
    final Set<Class<?>> glue = new LinkedHashSet<>();
    final List<BuildProblem> errors = new ArrayList<>();
    /** What is wrong with the glue itself, such as a {@code @Where} that cannot be read: every scenario misses it. */
    final List<BuildProblem> glueErrors = new ArrayList<>();
    final List<BuildProblem> failing = new ArrayList<>();
    private final Map<Integer, List<BuildProblem>> tagProblems;
    final BindingResolver bindings = new BindingResolver(message -> glueErrors.add(
            BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.WHERE_INVALID, "", 0, message)));
    final List<BuildProblem> warnings = new ArrayList<>();
    private final Map<String, Integer> idCounts = new HashMap<>();
    private @Nullable Feature feature;
    private @Nullable Rule rule;

    private final TagConstraints tagConstraints;
    private final Wrappers wrappers;
    private final StepLeaves leaves;

    public FileBuild(Definitions definitions, String path, URI uri, String featurePackage, boolean checked,
                     Map<Integer, List<BuildProblem>> tagProblems) {
        this.path = path;
        this.uri = uri;
        this.featurePackage = featurePackage;
        this.checked = checked;
        this.tagProblems = tagProblems;
        this.tagConstraints = new TagConstraints(definitions, this);
        this.wrappers = new Wrappers(definitions, this);
        this.leaves = new StepLeaves(definitions, this);
    }

    /** The tree of {@code features}, or why the file cannot run. */
    public TreeBuilder.Built build(List<Feature> features) {
        List<Container> built = new ArrayList<>();
        for (Feature feature : features) {
            built.add(feature(feature));
        }
        List<BuildProblem> problems = new ArrayList<>(errors);
        problems.addAll(glueErrors);
        boolean runs = problems.isEmpty();
        problems.addAll(failing);
        problems.addAll(warnings);
        return runs ? new TreeBuilder.Built(built, glue, problems) : new TreeBuilder.Built(List.of(), Set.of(), problems);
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
        List<Tag> tags = Definitions.concat(featureTags, rule.tags());
        this.rule = rule;
        List<Node> children = new ArrayList<>();
        for (Scenario scenario : rule.scenarios()) {
            children.add(scenarioOrOutline(scenario, tags, featureBackground, rule.background()));
        }
        this.rule = null;
        return container(Descriptor.Kind.RULE, rule.name(), "rule", rule.line(), rule.column(),
                source(rule.rawKeyword(), "Rule", rule.description(), rule.tags(), rule.background()),
                tags, rule.tags(), new Definitions.RuleTarget(currentFeature(), rule, tags), rule.tags(), List.of(),
                OnChildFailure.CONTINUE, children);
    }

    private Container scenarioOrOutline(Scenario scenario, List<Tag> enclosingTags,
                                        @Nullable Background featureBackground,
                                        @Nullable Background ruleBackground) {
        if (!scenario.isOutline()) {
            return scenario(scenario, enclosingTags, featureBackground, ruleBackground);
        }
        List<Tag> outlineTags = Definitions.concat(enclosingTags, scenario.tags());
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
                    examples.tags()), Definitions.concat(outlineTags, examples.tags()), examples.tags(), null, List.of(),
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
        List<Tag> tags = Definitions.concat(enclosingTags, scenario.tags());
        QueryTarget target = ModelQueryTarget.of(currentFeature(), rule, scenario);
        boolean hasSteps = !scenario.steps().isEmpty();
        List<Node> children = new ArrayList<>();
        if (hasSteps) {
            List<Around> stepArounds = wrappers.glueArounds(Definitions.STEP_SCOPE, target);
            if (featureBackground != null) {
                leaves.steps(featureBackground.steps(), true, scenario, target, tags, stepArounds, children);
            }
            if (ruleBackground != null) {
                leaves.steps(ruleBackground.steps(), true, scenario, target, tags, stepArounds, children);
            }
            leaves.steps(scenario.steps(), false, scenario, target, tags, stepArounds, children);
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
                wrappers.policies(tags, scenario, target), OnChildFailure.STOP, children);
        List<Around> scenarioConfigurers = wrappers.scenarioConfigurers(scenario.tags(), enclosingTags, target,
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
        List<Constraint> constraints = tagConstraints.constraints(ownTags, line);
        List<Around> wrapping = new ArrayList<>();
        if (target != null && !configurerTags.isEmpty()) {
            wrapping.addAll(wrappers.configurers(configurerTags, target, line));
        }
        if (scope != null && target != null) {
            wrapping.addAll(wrappers.glueArounds(scope, target));
        }
        return new Container(descriptor(uniqueId(path + ":" + line), kind, name, scope, line, column, tags, source,
                null), 1,
                onChildFailure, policies, wrapping, constraints, children);
    }

    Descriptor descriptor(String id, Descriptor.Kind kind, String name, @Nullable String scope, int line,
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

    String uniqueId(String base) {
        int seen = idCounts.merge(base, 1, Integer::sum);
        return seen == 1 ? base : base + "#" + seen;
    }
}
