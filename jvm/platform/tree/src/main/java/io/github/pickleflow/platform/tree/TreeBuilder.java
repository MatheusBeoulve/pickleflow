package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.tree.internal.Definitions;
import io.github.pickleflow.platform.tree.internal.FileBuild;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    private final Definitions definitions;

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
        this.definitions = new Definitions(steps, parameterTypes, arounds, tags, configurers);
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
        return new FileBuild(definitions, path, uri, FeaturePaths.packageOf(path), checked, tagProblems).build(features);
    }

    /**
     * Returns the compiled {@link StepMatcher} for the features of {@code featurePackage}, caching and reusing one
     * matcher across all packages when no step or parameter type has package visibility.
     *
     * @param featurePackage package of the feature file being checked or built
     * @return the step matcher for the definitions and parameter types reaching {@code featurePackage}
     */
    public StepMatcher matcher(String featurePackage) {
        return definitions.matcher(featurePackage);
    }
}
