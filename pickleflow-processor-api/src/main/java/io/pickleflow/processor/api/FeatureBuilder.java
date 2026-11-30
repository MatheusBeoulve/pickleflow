package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.injection.api.ObjectFactory;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * Receives a {@link CompiledFeature}, implemented by the runtime. Calls form a tree: {@link #feature},
 * {@link #rule}, {@link #outline}, {@link #group} and {@link #scenario} open a node that {@link #end} closes; steps
 * go in scenarios; hooks attach to the node open when they are added. Every decision (which glue runs each step,
 * which hooks apply where, which group a scenario runs in) was taken by the processor, so the runtime only builds and
 * schedules what it is given, and selects scenarios with its configuration.
 */
public interface FeatureBuilder {

    /**
     * Declares glue the feature runs, created by {@code factory} in each scenario's scope.
     *
     * @param type    the glue class
     * @param factory creates it, resolving its dependencies from the scope's objects
     * @param <T>     the glue class
     * @return this builder
     */
    <T> FeatureBuilder glue(Class<T> type, Function<? super ObjectFactory, ? extends T> factory);

    /**
     * Declares glue the feature runs, registered as a class in each scenario's scope (for glue the processor cannot
     * construct itself).
     *
     * @param type the glue class
     * @return this builder
     */
    FeatureBuilder glue(Class<?> type);

    /**
     * Opens the feature, the root of the tree.
     *
     * @param name its name
     * @param line its line
     * @param tags its own tags
     * @return this builder
     */
    FeatureBuilder feature(String name, int line, List<Tag> tags);

    /**
     * Opens a rule of the feature.
     *
     * @param name its name
     * @param line its line
     * @param tags its own tags
     * @return this builder
     */
    FeatureBuilder rule(String name, int line, List<Tag> tags);

    /**
     * Opens a scenario outline; the scenarios it holds are its examples.
     *
     * @param name its name
     * @param line its line
     * @param tags its own tags
     * @return this builder
     */
    FeatureBuilder outline(String name, int line, List<Tag> tags);

    /**
     * Opens an execution group of the feature (from a {@code @Meta @Group} tag), which scenarios join by name.
     * Groups schedule scenarios; they are not containers of the feature's tree.
     *
     * @param name        its name, unique in the feature
     * @param strategy    how its scenarios run
     * @param concurrency its worker limit for {@link Group.Strategy#POOL}, else {@code 0}
     * @return this builder
     */
    FeatureBuilder group(String name, Group.Strategy strategy, int concurrency);

    /**
     * Opens a scenario (an example, inside an outline).
     *
     * @param name  its name
     * @param line  its line (an example's row line)
     * @param group the {@link #group} it runs in, already opened and closed, or {@code null}
     * @param tags  its own tags
     * @return this builder
     */
    FeatureBuilder scenario(String name, int line, @Nullable String group, List<Tag> tags);

    /**
     * Adds a step to the open scenario.
     *
     * @param keyword its keyword
     * @param text    its text
     * @param line    its line
     * @param action  runs it
     * @return this builder
     */
    FeatureBuilder step(StepKeyword keyword, String text, int line, StepAction action);

    /**
     * Adds a step with a data table to the open scenario.
     *
     * @param keyword its keyword
     * @param text    its text
     * @param line    its line
     * @param table   its data table
     * @param action  runs it
     * @return this builder
     */
    FeatureBuilder step(StepKeyword keyword, String text, int line, DataTable table, StepAction action);

    /**
     * Adds a step with a DocString to the open scenario.
     *
     * @param keyword   its keyword
     * @param text      its text
     * @param line      its line
     * @param docString its DocString
     * @param action    runs it
     * @return this builder
     */
    FeatureBuilder step(StepKeyword keyword, String text, int line, DocString docString, StepAction action);

    /**
     * Wraps the open node (feature, group, or scenario) once.
     *
     * @param order lower runs outer
     * @param hook  the hook
     * @return this builder
     */
    FeatureBuilder around(int order, Hook hook);

    /**
     * Wraps each worker of the open group.
     *
     * @param order lower runs outer
     * @param hook  the hook
     * @return this builder
     */
    FeatureBuilder aroundWorker(int order, Hook hook);

    /**
     * Wraps each step of the open scenario.
     *
     * @param order lower runs outer
     * @param hook  the hook
     * @return this builder
     */
    FeatureBuilder aroundEach(int order, Hook hook);

    /**
     * Closes the open node.
     *
     * @return this builder
     */
    FeatureBuilder end();
}
