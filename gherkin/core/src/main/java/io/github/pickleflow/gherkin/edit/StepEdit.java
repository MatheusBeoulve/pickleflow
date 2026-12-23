package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.List;
import java.util.Objects;

/**
 * Edit handle for a step of a {@link GherkinDocument}: each edit returns a handle on the edited document.
 *
 * @since 0.1.0
 */
public final class StepEdit {

    final GherkinDocument doc;
    private final int featureIndex;
    private final int ruleIndex;
    private final int scenarioIndex;
    private final int stepIndex;

    StepEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex) {
        this.doc = doc;
        this.featureIndex = featureIndex;
        this.ruleIndex = ruleIndex;
        this.scenarioIndex = scenarioIndex;
        this.stepIndex = stepIndex;
    }

    /**
     * @return the underlying document
     */
    public GherkinDocument document() {
        return doc;
    }

    /**
     * @param text new step text (without keyword)
     * @return an updated handle
     */
    public StepEdit setText(String text) {
        Objects.requireNonNull(text, "text");
        return wrap(DocumentTables.setStepText(doc.state, node(), text));
    }

    /**
     * @param rawKeyword exact step keyword to write (such as {@code "When"} or {@code "*"})
     * @return an updated handle
     */
    public StepEdit setKeyword(String rawKeyword) {
        Objects.requireNonNull(rawKeyword, "rawKeyword");
        return wrap(DocumentTables.setStepKeyword(doc.state, node(), rawKeyword));
    }

    /**
     * @param keyword canonical step keyword, written using the enclosing feature's dialect
     * @return an updated handle
     */
    public StepEdit setKeyword(StepKeyword keyword) {
        Objects.requireNonNull(keyword, "keyword");
        GherkinDialect dialect = doc.state.tree().dialect(doc.state.featureAt(featureIndex));
        return setKeyword(dialect.defaultStepKeyword(keyword).strip());
    }

    /**
     * Updates one cell of this step's data table and realigns only this table.
     *
     * @param row    0-based row index
     * @param column 0-based column index
     * @param value  new unescaped cell value
     * @return an updated handle
     * @throws GherkinException if the step has no table or the coordinates are out of range
     */
    public StepEdit setCell(int row, int column, String value) {
        Objects.requireNonNull(value, "value");
        return wrap(DocumentTables.setTableCell(doc.state, stepTable(), row, column, value));
    }

    /**
     * Appends a row to this step's data table and realigns only this table.
     *
     * @param cells unescaped cell values
     * @return an updated handle
     * @throws GherkinException if the step has no table or the row width does not match
     */
    public StepEdit addRow(List<String> cells) {
        Objects.requireNonNull(cells, "cells");
        return wrap(DocumentTables.addTableRow(doc.state, stepTable(), cells));
    }

    /**
     * Removes a row from this step's data table.
     *
     * @param row 0-based row index
     * @return an updated handle
     * @throws GherkinException if the step has no table or {@code row} is out of range
     */
    public StepEdit removeRow(int row) {
        return wrap(DocumentTables.removeTableRow(doc.state, stepTable(), row, false));
    }

    private SyntaxNode node() {
        SyntaxNode parent = scenarioIndex < 0
                ? doc.state.backgroundAt(featureIndex, ruleIndex)
                : doc.state.scenarioAt(featureIndex, ruleIndex, scenarioIndex);
        return doc.state.childAt(parent, NodeKind.STEP, stepIndex, "step");
    }

    private SyntaxNode stepTable() {
        SyntaxNode table = node().node(NodeKind.DATA_TABLE);
        if (table == null) {
            throw new GherkinException("Step has no data table");
        }
        return table;
    }

    private StepEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private StepEdit wrap(GherkinDocument updated) {
        return updated == doc ? this : new StepEdit(updated, featureIndex, ruleIndex, scenarioIndex, stepIndex);
    }
}
