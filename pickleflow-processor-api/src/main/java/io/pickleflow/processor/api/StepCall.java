package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import org.jspecify.annotations.Nullable;

/**
 * Runtime view of a matched step execution passed to zero-reflection {@link GlueDefinition.StepInvoker} bindings.
 */
public interface StepCall {

    /**
     * @return enclosing parsed feature
     */
    Feature feature();

    /**
     * @return enclosing rule, or {@code null} when the scenario sits directly under the feature
     */
    @Nullable Rule rule();

    /**
     * @return enclosing scenario
     */
    Scenario scenario();

    /**
     * @return matched step AST node
     */
    StepNode step();

    /**
     * Returns the 0-based captured raw argument text for placeholder/group {@code index}.
     *
     * @param index 0-based capture index
     * @return raw matched text
     */
    String capture(int index);

    /**
     * Returns the 0-based captured argument text with surrounding single or double quotes stripped and escaped
     * characters unescaped.
     *
     * @param index 0-based capture index
     * @return unquoted argument text
     */
    String unquotedCapture(int index);

    /**
     * @return step DataTable argument (throws if step has no DataTable)
     */
    DataTable dataTable();

    /**
     * @return step DocString argument (throws if step has no DocString)
     */
    DocString docString();

    /**
     * Looks up a required effective tag matching {@code name} or any {@code aliases} on the active target.
     *
     * @param name    primary tag name (without leading {@code @})
     * @param aliases optional alternate tag names
     * @return matched tag
     */
    Tag requireTag(String name, String... aliases);
}
