package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.List;
import java.util.Objects;

/**
 * Edit handle for an {@code Examples} block of a {@link GherkinDocument}: each edit returns a handle on the edited
 * document.
 *
 * @since 0.1.0
 */
public final class ExamplesEdit {

    final GherkinDocument doc;
    private final int featureIndex;
    private final int ruleIndex;
    private final int scenarioIndex;
    private final int examplesIndex;

    ExamplesEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex,
                         int examplesIndex) {
        this.doc = doc;
        this.featureIndex = featureIndex;
        this.ruleIndex = ruleIndex;
        this.scenarioIndex = scenarioIndex;
        this.examplesIndex = examplesIndex;
    }

    /**
     * @return the underlying document
     */
    public GherkinDocument document() {
        return doc;
    }

    /**
     * @param name new examples block name
     * @return an updated handle
     */
    public ExamplesEdit rename(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.renameNode(doc.state, node(), name));
    }

    /**
     * @param tag tag to add
     * @return an updated handle
     */
    public ExamplesEdit addTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        return wrap(DocumentStructure.addTagToElement(doc.state, doc.state.featureAt(featureIndex), node(), tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public ExamplesEdit addTag(String tag) {
        return addTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * Adds {@code tag} or replaces the existing tag with the same name (or vocabulary alias).
     *
     * @param tag tag to add or update
     * @return an updated handle
     */
    public ExamplesEdit putTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        return wrap(DocumentStructure.putTagOnElement(doc.state, doc.state.featureAt(featureIndex), node(), tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax or replaces an existing tag matching its name or vocabulary
     * alias.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public ExamplesEdit putTag(String tag) {
        return putTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * @param name tag name to remove (case-insensitive or vocabulary alias, with or without {@code @})
     * @return an updated handle
     */
    public ExamplesEdit removeTag(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.removeTagFromElement(doc.state, node(), name));
    }

    /**
     * Updates one cell of a data row (after the header row) and realigns only this examples table.
     *
     * @param dataRow 0-based data row index
     * @param column  0-based column index
     * @param value   new unescaped cell value
     * @return an updated handle
     * @throws GherkinException if the table or coordinates do not exist
     */
    public ExamplesEdit setCell(int dataRow, int column, String value) {
        Objects.requireNonNull(value, "value");
        if (dataRow < 0) {
            throw new GherkinException("No data row at index " + dataRow);
        }
        return wrap(DocumentTables.setTableCell(doc.state, examplesTable(), dataRow + 1, column, value));
    }

    /**
     * Appends a data row to this examples table and realigns only this table.
     *
     * @param cells unescaped cell values
     * @return an updated handle
     * @throws GherkinException if the row width does not match the header
     */
    public ExamplesEdit addRow(List<String> cells) {
        Objects.requireNonNull(cells, "cells");
        return wrap(DocumentTables.addTableRow(doc.state, examplesTable(), cells));
    }

    /**
     * Removes a data row (after the header row) from this examples table.
     *
     * @param dataRow 0-based data row index
     * @return an updated handle
     * @throws GherkinException if {@code dataRow} is out of range
     */
    public ExamplesEdit removeRow(int dataRow) {
        if (dataRow < 0) {
            throw new GherkinException("No data row at index " + dataRow);
        }
        return wrap(DocumentTables.removeTableRow(doc.state, examplesTable(), dataRow + 1, true));
    }

    private SyntaxNode node() {
        SyntaxNode scenario = doc.state.scenarioAt(featureIndex, ruleIndex, scenarioIndex);
        return doc.state.childAt(scenario, NodeKind.EXAMPLES, examplesIndex, "examples");
    }

    private SyntaxNode examplesTable() {
        SyntaxNode table = node().node(NodeKind.DATA_TABLE);
        if (table == null || table.node(NodeKind.ROW) == null) {
            throw new GherkinException("Examples block has no table");
        }
        return table;
    }

    private ExamplesEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private ExamplesEdit wrap(GherkinDocument updated) {
        return updated == doc ? this
                : new ExamplesEdit(updated, featureIndex, ruleIndex, scenarioIndex, examplesIndex);
    }
}
