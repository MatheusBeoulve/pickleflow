package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Edit handle for a {@code Background} of a {@link GherkinDocument}: each edit returns a handle on the edited
 * document.
 *
 * @since 0.1.0
 */
public final class BackgroundEdit {

    final GherkinDocument doc;
    private final int featureIndex;
    private final int ruleIndex;

    BackgroundEdit(GherkinDocument doc, int featureIndex, int ruleIndex) {
        this.doc = doc;
        this.featureIndex = featureIndex;
        this.ruleIndex = ruleIndex;
    }

    /**
     * @return the underlying document
     */
    public GherkinDocument document() {
        return doc;
    }

    /**
     * @param name new background name
     * @return an updated handle
     */
    public BackgroundEdit rename(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.renameNode(doc.state, node(), name));
    }

    /**
     * @param index 0-based step index
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no step exists at {@code index}
     */
    public BackgroundEdit editStep(int index, UnaryOperator<StepEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.STEP, index, "step");
        StepEdit updated = Objects.requireNonNull(
                edit.apply(new StepEdit(doc, featureIndex, ruleIndex, -1, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param step step to append
     * @return an updated handle
     */
    public BackgroundEdit addStep(StepNode step) {
        Objects.requireNonNull(step, "step");
        return wrap(DocumentTables.addStepToNode(doc.state, doc.state.featureAt(featureIndex), node(), step));
    }

    /**
     * @param index 0-based step index
     * @return an updated handle
     * @throws GherkinException if no step exists at {@code index}
     */
    public BackgroundEdit removeStep(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.STEP, index, "step")));
    }

    private SyntaxNode node() {
        return doc.state.backgroundAt(featureIndex, ruleIndex);
    }

    private BackgroundEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private BackgroundEdit wrap(GherkinDocument updated) {
        return updated == doc ? this : new BackgroundEdit(updated, featureIndex, ruleIndex);
    }
}
