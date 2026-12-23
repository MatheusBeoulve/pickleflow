package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Edit handle for a {@code Scenario} or {@code Scenario Outline} of a {@link GherkinDocument}: each edit returns a
 * handle on the edited document.
 *
 * @since 0.1.0
 */
public final class ScenarioEdit {

    final GherkinDocument doc;
    private final int featureIndex;
    private final int ruleIndex;
    private final int scenarioIndex;

    ScenarioEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex) {
        this.doc = doc;
        this.featureIndex = featureIndex;
        this.ruleIndex = ruleIndex;
        this.scenarioIndex = scenarioIndex;
    }

    /**
     * @return the underlying document
     */
    public GherkinDocument document() {
        return doc;
    }

    /**
     * @param name new scenario name
     * @return an updated handle
     */
    public ScenarioEdit rename(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.renameNode(doc.state, node(), name));
    }

    /**
     * @param tag tag to add
     * @return an updated handle
     */
    public ScenarioEdit addTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        return wrap(DocumentStructure.addTagToElement(doc.state, feature(), node(), tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public ScenarioEdit addTag(String tag) {
        return addTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * Adds {@code tag} or replaces the existing tag with the same name (or vocabulary alias).
     *
     * @param tag tag to add or update
     * @return an updated handle
     */
    public ScenarioEdit putTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        return wrap(DocumentStructure.putTagOnElement(doc.state, feature(), node(), tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax or replaces an existing tag matching its name or vocabulary
     * alias.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public ScenarioEdit putTag(String tag) {
        return putTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * @param name tag name to remove (case-insensitive or vocabulary alias, with or without {@code @})
     * @return an updated handle
     */
    public ScenarioEdit removeTag(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.removeTagFromElement(doc.state, node(), name));
    }

    /**
     * @param index 0-based step index
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no step exists at {@code index}
     */
    public ScenarioEdit editStep(int index, UnaryOperator<StepEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.STEP, index, "step");
        StepEdit updated = Objects.requireNonNull(
                edit.apply(new StepEdit(doc, featureIndex, ruleIndex, scenarioIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param step step to append
     * @return an updated handle
     */
    public ScenarioEdit addStep(StepNode step) {
        Objects.requireNonNull(step, "step");
        return wrap(DocumentTables.addStepToNode(doc.state, feature(), node(), step));
    }

    /**
     * @param index 0-based step index
     * @return an updated handle
     * @throws GherkinException if no step exists at {@code index}
     */
    public ScenarioEdit removeStep(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.STEP, index, "step")));
    }

    /**
     * @param index 0-based examples block index
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no examples block exists at {@code index}
     */
    public ScenarioEdit editExamples(int index, UnaryOperator<ExamplesEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.EXAMPLES, index, "examples");
        ExamplesEdit updated = Objects.requireNonNull(
                edit.apply(new ExamplesEdit(doc, featureIndex, ruleIndex, scenarioIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param name exact examples block name
     * @param edit changes to apply
     * @return an updated handle
     * @throws GherkinException if no examples block has {@code name}
     */
    public ScenarioEdit editExamples(String name, UnaryOperator<ExamplesEdit> edit) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(edit, "edit");
        int index = DocumentState.indexByName(node().nodes(NodeKind.EXAMPLES), name, "examples");
        ExamplesEdit updated = Objects.requireNonNull(
                edit.apply(new ExamplesEdit(doc, featureIndex, ruleIndex, scenarioIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param index 0-based examples block index
     * @return an updated handle
     * @throws GherkinException if no examples block exists at {@code index}
     */
    public ScenarioEdit removeExamples(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.EXAMPLES, index, "examples")));
    }

    private SyntaxNode feature() {
        return doc.state.featureAt(featureIndex);
    }

    private SyntaxNode node() {
        return doc.state.scenarioAt(featureIndex, ruleIndex, scenarioIndex);
    }

    private ScenarioEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private ScenarioEdit wrap(GherkinDocument updated) {
        return updated == doc ? this : new ScenarioEdit(updated, featureIndex, ruleIndex, scenarioIndex);
    }
}
