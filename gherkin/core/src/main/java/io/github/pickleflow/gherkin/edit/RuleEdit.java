package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Edit handle for a {@code Rule} of a {@link GherkinDocument}: each edit returns a handle on the edited document.
 *
 * @since 0.1.0
 */
public final class RuleEdit {

    final GherkinDocument doc;
    private final int featureIndex;
    private final int ruleIndex;

    RuleEdit(GherkinDocument doc, int featureIndex, int ruleIndex) {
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
     * @param name new rule name
     * @return an updated handle
     */
    public RuleEdit rename(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.renameNode(doc.state, node(), name));
    }

    /**
     * @param tag tag to add
     * @return an updated handle
     */
    public RuleEdit addTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        return wrap(DocumentStructure.addTagToElement(doc.state, feature(), node(), tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public RuleEdit addTag(String tag) {
        return addTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * Adds {@code tag} or replaces the existing tag with the same name (or vocabulary alias).
     *
     * @param tag tag to add or update
     * @return an updated handle
     */
    public RuleEdit putTag(Tag tag) {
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
    public RuleEdit putTag(String tag) {
        return putTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * @param name tag name to remove (case-insensitive or vocabulary alias, with or without {@code @})
     * @return an updated handle
     */
    public RuleEdit removeTag(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.removeTagFromElement(doc.state, node(), name));
    }

    /**
     * @param edit changes to apply to this rule's background
     * @return an updated handle
     * @throws GherkinException if the rule has no background
     */
    public RuleEdit editBackground(UnaryOperator<BackgroundEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        if (node().node(NodeKind.BACKGROUND) == null) {
            throw new GherkinException("Rule has no background");
        }
        BackgroundEdit updated = Objects.requireNonNull(
                edit.apply(new BackgroundEdit(doc, featureIndex, ruleIndex)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param index 0-based scenario index in this rule
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no scenario exists at {@code index}
     */
    public RuleEdit editScenario(int index, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario");
        ScenarioEdit updated = Objects.requireNonNull(
                edit.apply(new ScenarioEdit(doc, featureIndex, ruleIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param name exact scenario name in this rule
     * @param edit changes to apply
     * @return an updated handle
     * @throws GherkinException if no scenario has {@code name}
     */
    public RuleEdit editScenario(String name, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(edit, "edit");
        int index = DocumentState.indexByName(node().nodes(NodeKind.SCENARIO), name, "scenario");
        ScenarioEdit updated = Objects.requireNonNull(
                edit.apply(new ScenarioEdit(doc, featureIndex, ruleIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param scenario scenario to append to this rule
     * @return an updated handle
     */
    public RuleEdit addScenario(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        return wrap(DocumentStructure.addScenarioToNode(doc.state, feature(), node(), scenario));
    }

    /**
     * @param index 0-based scenario index
     * @return an updated handle
     * @throws GherkinException if no scenario exists at {@code index}
     */
    public RuleEdit removeScenario(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario")));
    }

    /**
     * @param name exact scenario name
     * @return an updated handle
     * @throws GherkinException if no scenario has {@code name}
     */
    public RuleEdit removeScenario(String name) {
        Objects.requireNonNull(name, "name");
        int index = DocumentState.indexByName(node().nodes(NodeKind.SCENARIO), name, "scenario");
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario")));
    }

    private SyntaxNode feature() {
        return doc.state.featureAt(featureIndex);
    }

    private SyntaxNode node() {
        return doc.state.childAt(feature(), NodeKind.RULE, ruleIndex, "rule");
    }

    private RuleEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private RuleEdit wrap(GherkinDocument updated) {
        return updated == doc ? this : new RuleEdit(updated, featureIndex, ruleIndex);
    }
}
