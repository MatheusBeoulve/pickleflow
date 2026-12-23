package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Edit handle for a {@code Feature} of a {@link GherkinDocument}: each edit returns a handle on the edited document.
 *
 * @since 0.1.0
 */
public final class FeatureEdit {

    final GherkinDocument doc;
    private final int featureIndex;

    FeatureEdit(GherkinDocument doc, int featureIndex) {
        this.doc = doc;
        this.featureIndex = featureIndex;
    }

    /**
     * @return the underlying document
     */
    public GherkinDocument document() {
        return doc;
    }

    /**
     * @param name new feature name
     * @return an updated handle
     */
    public FeatureEdit rename(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.renameNode(doc.state, node(), name));
    }

    /**
     * @param tag tag to add
     * @return an updated handle
     */
    public FeatureEdit addTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        SyntaxNode feature = node();
        return wrap(DocumentStructure.addTagToElement(doc.state, feature, feature, tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax (such as {@code "@smoke"} or {@code "@Jira(\"PAY-402\")"}).
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public FeatureEdit addTag(String tag) {
        return addTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * Adds {@code tag} or replaces the existing tag with the same name (or vocabulary alias).
     *
     * @param tag tag to add or update
     * @return an updated handle
     */
    public FeatureEdit putTag(Tag tag) {
        Objects.requireNonNull(tag, "tag");
        SyntaxNode feature = node();
        return wrap(DocumentStructure.putTagOnElement(doc.state, feature, feature, tag));
    }

    /**
     * Adds a tag written in Extended Gherkin syntax or replaces an existing tag matching its name or vocabulary
     * alias.
     *
     * @param tag tag text (with or without leading {@code @})
     * @return an updated handle
     */
    public FeatureEdit putTag(String tag) {
        return putTag(DocumentState.parseTag(Objects.requireNonNull(tag, "tag")));
    }

    /**
     * Removes all tags matching {@code name} (case-insensitive or vocabulary alias, with or without {@code @}) on
     * this feature.
     *
     * @param name tag name
     * @return an updated handle
     */
    public FeatureEdit removeTag(String name) {
        Objects.requireNonNull(name, "name");
        return wrap(DocumentStructure.removeTagFromElement(doc.state, node(), name));
    }

    /**
     * @param edit changes to apply to this feature's background
     * @return an updated handle
     * @throws GherkinException if the feature has no background
     */
    public FeatureEdit editBackground(UnaryOperator<BackgroundEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        if (node().node(NodeKind.BACKGROUND) == null) {
            throw new GherkinException("Feature has no background");
        }
        BackgroundEdit updated = Objects.requireNonNull(
                edit.apply(new BackgroundEdit(doc, featureIndex, -1)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param index 0-based top-level scenario index in this feature
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no scenario exists at {@code index}
     */
    public FeatureEdit editScenario(int index, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario");
        ScenarioEdit updated = Objects.requireNonNull(
                edit.apply(new ScenarioEdit(doc, featureIndex, -1, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param name exact scenario name among this feature's top-level scenarios
     * @param edit changes to apply
     * @return an updated handle
     * @throws GherkinException if no scenario has {@code name}
     */
    public FeatureEdit editScenario(String name, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(edit, "edit");
        int index = DocumentState.indexByName(node().nodes(NodeKind.SCENARIO), name, "scenario");
        ScenarioEdit updated = Objects.requireNonNull(
                edit.apply(new ScenarioEdit(doc, featureIndex, -1, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param scenario scenario to add to this feature
     * @return an updated handle
     */
    public FeatureEdit addScenario(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        SyntaxNode feature = node();
        return wrap(DocumentStructure.addScenarioToNode(doc.state, feature, feature, scenario));
    }

    /**
     * @param index 0-based top-level scenario index
     * @return an updated handle
     * @throws GherkinException if no scenario exists at {@code index}
     */
    public FeatureEdit removeScenario(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario")));
    }

    /**
     * @param name exact top-level scenario name
     * @return an updated handle
     * @throws GherkinException if no scenario has {@code name}
     */
    public FeatureEdit removeScenario(String name) {
        Objects.requireNonNull(name, "name");
        int index = DocumentState.indexByName(node().nodes(NodeKind.SCENARIO), name, "scenario");
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.SCENARIO, index, "scenario")));
    }

    /**
     * @param index 0-based rule index in this feature
     * @param edit  changes to apply
     * @return an updated handle
     * @throws GherkinException if no rule exists at {@code index}
     */
    public FeatureEdit editRule(int index, UnaryOperator<RuleEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        doc.state.childAt(node(), NodeKind.RULE, index, "rule");
        RuleEdit updated = Objects.requireNonNull(
                edit.apply(new RuleEdit(doc, featureIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param name exact rule name in this feature
     * @param edit changes to apply
     * @return an updated handle
     * @throws GherkinException if no rule has {@code name}
     */
    public FeatureEdit editRule(String name, UnaryOperator<RuleEdit> edit) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(edit, "edit");
        int index = DocumentState.indexByName(node().nodes(NodeKind.RULE), name, "rule");
        RuleEdit updated = Objects.requireNonNull(
                edit.apply(new RuleEdit(doc, featureIndex, index)), "edit result");
        return wrap(updated.doc);
    }

    /**
     * @param rule rule to append to this feature
     * @return an updated handle
     */
    public FeatureEdit addRule(Rule rule) {
        Objects.requireNonNull(rule, "rule");
        return wrap(DocumentStructure.addRuleToFeature(doc.state, node(), rule));
    }

    /**
     * @param index 0-based rule index
     * @return an updated handle
     * @throws GherkinException if no rule exists at {@code index}
     */
    public FeatureEdit removeRule(int index) {
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.RULE, index, "rule")));
    }

    /**
     * @param name exact rule name
     * @return an updated handle
     * @throws GherkinException if no rule has {@code name}
     */
    public FeatureEdit removeRule(String name) {
        Objects.requireNonNull(name, "name");
        int index = DocumentState.indexByName(node().nodes(NodeKind.RULE), name, "rule");
        return wrap(DocumentStructure.removeElementNode(doc.state,
                doc.state.childAt(node(), NodeKind.RULE, index, "rule")));
    }

    private SyntaxNode node() {
        return doc.state.featureAt(featureIndex);
    }

    private FeatureEdit wrap(DocumentState updated) {
        return wrap(doc.wrap(updated));
    }

    private FeatureEdit wrap(GherkinDocument updated) {
        return updated == doc ? this : new FeatureEdit(updated, featureIndex);
    }
}
