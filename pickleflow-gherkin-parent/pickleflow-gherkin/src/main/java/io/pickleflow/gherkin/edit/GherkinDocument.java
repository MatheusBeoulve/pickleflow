package io.pickleflow.gherkin.edit;

import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.GherkinException;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.writer.GherkinWriter;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * A Gherkin text paired with its {@link SyntaxTree} for surgical, text-preserving edits. Changes splice only the
 * targeted parts via {@link TextEdit}, leaving untouched formatting, comments, line endings, indentation and keyword
 * choices intact, while accumulating minimal non-overlapping {@link #edits()} relative to the original text.
 *
 * <pre>{@code
 * GherkinDocument updated = GherkinDocument.parse(text)
 *         .editFeature("Checkout", feature -> feature
 *                 .addTag("@Jira(\"PAY-402\")")
 *                 .editScenario("Pays", scenario -> scenario
 *                         .editStep(0, step -> step.setCell(1, 0, "B"))));
 * String newText = updated.text();
 * List<TextEdit> edits = updated.edits();
 * }</pre>
 *
 * <p>Instances and edit handles are immutable and return new copies on every edit.</p>
 *
 * @since 0.1.0
 */
public final class GherkinDocument {

    /**
     * Coordinates of a matched scenario in the document.
     *
     * @param featureIndex  0-based feature index
     * @param ruleIndex     0-based rule index, or {@code -1} for a top-level scenario
     * @param scenarioIndex 0-based scenario index within its enclosing feature or rule
     */
    public record ScenarioMatch(int featureIndex, int ruleIndex, int scenarioIndex) {

        /**
         * @return {@code true} if the scenario is enclosed in a rule
         */
        public boolean inRule() {
            return ruleIndex >= 0;
        }
    }

    private final DocumentState state;

    private GherkinDocument(DocumentState state) {
        this.state = state;
    }

    /**
     * @param text Gherkin text in English
     * @return an editable document
     */
    public static GherkinDocument parse(String text) {
        return parse(text, GherkinDialects.standard(), DocStringLanguages.none());
    }

    /**
     * @param text     Gherkin text
     * @param dialects the dialects a {@code # language:} header may name
     * @return an editable document
     */
    public static GherkinDocument parse(String text, GherkinDialects dialects) {
        return parse(text, dialects, DocStringLanguages.none());
    }

    /**
     * @param text       Gherkin text
     * @param vocabulary provides dialects and tag types (including tag aliases)
     * @return an editable document
     */
    public static GherkinDocument parse(String text, GherkinVocabulary vocabulary) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(vocabulary, "vocabulary");
        return new GherkinDocument(DocumentState.parse(text, vocabulary, DocStringLanguages.none()));
    }

    /**
     * @param text               Gherkin text
     * @param dialects           the dialects a {@code # language:} header may name
     * @param docStringLanguages DocString languages used when formatting
     * @return an editable document
     */
    public static GherkinDocument parse(String text, GherkinDialects dialects,
                                        DocStringLanguages docStringLanguages) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(dialects, "dialects");
        Objects.requireNonNull(docStringLanguages, "docStringLanguages");
        GherkinVocabulary vocabulary = GherkinVocabulary.standard().toBuilder().dialects(dialects).build();
        return new GherkinDocument(DocumentState.parse(text, vocabulary, docStringLanguages));
    }

    /**
     * @param text    Gherkin text
     * @param gherkin provides the vocabulary (dialects and tag aliases) and DocString languages
     * @return an editable document
     */
    public static GherkinDocument parse(String text, Gherkin gherkin) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(gherkin, "gherkin");
        return new GherkinDocument(DocumentState.parse(text, gherkin.vocabulary(), gherkin.docStringLanguages()));
    }

    /**
     * @return the current text
     */
    public String text() {
        return state.text();
    }

    /**
     * @return the syntax tree of {@link #text()}
     */
    public SyntaxTree tree() {
        return state.tree();
    }

    /**
     * @return the syntax problems of {@link #text()}
     */
    public List<Diagnostic> errors() {
        return state.tree().errors();
    }

    /**
     * Minimal sorted, non-overlapping edits relative to the originally parsed text such that
     * {@code TextEdit.apply(originalText, edits()).equals(text())}.
     *
     * @return edits from the original text to {@link #text()}
     */
    public List<TextEdit> edits() {
        return state.edits();
    }

    /**
     * @return the formatted text using {@link GherkinFormatter.Options#DEFAULT}, keeping the text's line separator
     */
    public String format() {
        return GherkinFormatter.format(state.tree(), state.docStringLanguages());
    }

    /**
     * @param options formatting options
     * @return the formatted text
     */
    public String format(GherkinFormatter.Options options) {
        return GherkinFormatter.format(state.tree(), state.docStringLanguages(),
                Objects.requireNonNull(options, "options"));
    }

    /**
     * @param edits non-overlapping edits to apply
     * @return the updated document
     */
    public GherkinDocument apply(TextEdit... edits) {
        return apply(Arrays.asList(edits));
    }

    /**
     * @param edits non-overlapping edits to apply
     * @return the updated document
     */
    public GherkinDocument apply(List<TextEdit> edits) {
        Objects.requireNonNull(edits, "edits");
        if (edits.isEmpty()) {
            return this;
        }
        return wrap(state.apply(edits));
    }

    // ------------------------------------------------------------------------------------------------
    // Document edits and queries
    // ------------------------------------------------------------------------------------------------

    /**
     * @param index 0-based feature index
     * @param edit  changes to apply to that feature
     * @return the updated document
     * @throws GherkinException if no feature exists at {@code index}
     */
    public GherkinDocument editFeature(int index, UnaryOperator<FeatureEdit> edit) {
        Objects.requireNonNull(edit, "edit");
        state.featureAt(index);
        FeatureEdit updated = Objects.requireNonNull(edit.apply(new FeatureEdit(this, index)), "edit result");
        return updated.doc;
    }

    /**
     * @param name exact feature name
     * @param edit changes to apply to the first feature with that name
     * @return the updated document
     * @throws GherkinException if no feature has {@code name}
     */
    public GherkinDocument editFeature(String name, UnaryOperator<FeatureEdit> edit) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(edit, "edit");
        int index = DocumentState.indexByName(state.tree().root().nodes(NodeKind.FEATURE), name, "feature");
        FeatureEdit updated = Objects.requireNonNull(edit.apply(new FeatureEdit(this, index)), "edit result");
        return updated.doc;
    }

    /**
     * Finds scenarios matching a PickleFlow query expression without requiring a {@link GherkinWriter}-clean document.
     *
     * @param query PickleFlow Query Language expression
     * @return coordinates of matching scenarios in document order
     */
    public List<ScenarioMatch> matchingScenarios(String query) {
        return matchingScenarios(Queries.parse(Objects.requireNonNull(query, "query")));
    }

    /**
     * Finds scenarios matching {@code query} in document order.
     *
     * @param query query expression
     * @return coordinates of matching scenarios in document order
     */
    public List<ScenarioMatch> matchingScenarios(QueryExpression query) {
        Objects.requireNonNull(query, "query");
        return DocumentQueries.matchingScenarios(state.tree(), query);
    }

    /**
     * Applies {@code edit} to every scenario matching the PickleFlow query text {@code query}, in document order.
     *
     * @param query PickleFlow Query Language expression
     * @param edit  changes to apply to each matching scenario
     * @return the updated document
     */
    public GherkinDocument editScenarios(String query, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(edit, "edit");
        return editScenarios(Queries.parse(query), edit);
    }

    /**
     * Applies {@code edit} to every scenario matching {@code query}, in document order.
     *
     * @param query query expression
     * @param edit  changes to apply to each matching scenario
     * @return the updated document
     */
    public GherkinDocument editScenarios(QueryExpression query, UnaryOperator<ScenarioEdit> edit) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(edit, "edit");
        List<ScenarioMatch> matches = matchingScenarios(query);
        if (matches.isEmpty()) {
            return this;
        }
        GherkinDocument current = this;
        for (ScenarioMatch match : matches) {
            ScenarioEdit handle = new ScenarioEdit(current, match.featureIndex(), match.ruleIndex(),
                    match.scenarioIndex());
            ScenarioEdit updated = Objects.requireNonNull(edit.apply(handle), "edit result");
            current = updated.doc;
        }
        return current;
    }

    /**
     * Appends {@code feature} to the document while leaving existing text untouched.
     *
     * @param feature the feature to append
     * @return the updated document
     * @throws GherkinException if the feature cannot be written
     */
    public GherkinDocument addFeature(Feature feature) {
        Objects.requireNonNull(feature, "feature");
        return wrap(DocumentStructure.addFeature(state, feature));
    }

    /**
     * @param index 0-based feature index
     * @return the document with that feature removed
     * @throws GherkinException if no feature exists at {@code index}
     */
    public GherkinDocument removeFeature(int index) {
        return wrap(DocumentStructure.removeElementNode(state, state.featureAt(index)));
    }

    /**
     * @param name exact feature name
     * @return the document with the first matching feature removed
     * @throws GherkinException if no feature has {@code name}
     */
    public GherkinDocument removeFeature(String name) {
        Objects.requireNonNull(name, "name");
        int index = DocumentState.indexByName(state.tree().root().nodes(NodeKind.FEATURE), name, "feature");
        return wrap(DocumentStructure.removeElementNode(state, state.featureAt(index)));
    }

    private GherkinDocument wrap(DocumentState updated) {
        return updated == state ? this : new GherkinDocument(updated);
    }

    // ------------------------------------------------------------------------------------------------
    // Edit handles
    // ------------------------------------------------------------------------------------------------

    /**
     * Edit handle for a {@code Feature}.
     */
    public static final class FeatureEdit {

        private final GherkinDocument doc;
        private final int featureIndex;

        private FeatureEdit(GherkinDocument doc, int featureIndex) {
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

    /**
     * Edit handle for a {@code Rule}.
     */
    public static final class RuleEdit {

        private final GherkinDocument doc;
        private final int featureIndex;
        private final int ruleIndex;

        private RuleEdit(GherkinDocument doc, int featureIndex, int ruleIndex) {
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

    /**
     * Edit handle for a {@code Background}.
     */
    public static final class BackgroundEdit {

        private final GherkinDocument doc;
        private final int featureIndex;
        private final int ruleIndex;

        private BackgroundEdit(GherkinDocument doc, int featureIndex, int ruleIndex) {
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

    /**
     * Edit handle for a {@code Scenario} or {@code Scenario Outline}.
     */
    public static final class ScenarioEdit {

        private final GherkinDocument doc;
        private final int featureIndex;
        private final int ruleIndex;
        private final int scenarioIndex;

        private ScenarioEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex) {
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

    /**
     * Edit handle for a {@code Step}.
     */
    public static final class StepEdit {

        private final GherkinDocument doc;
        private final int featureIndex;
        private final int ruleIndex;
        private final int scenarioIndex;
        private final int stepIndex;

        private StepEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex) {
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

    /**
     * Edit handle for an {@code Examples} block.
     */
    public static final class ExamplesEdit {

        private final GherkinDocument doc;
        private final int featureIndex;
        private final int ruleIndex;
        private final int scenarioIndex;
        private final int examplesIndex;

        private ExamplesEdit(GherkinDocument doc, int featureIndex, int ruleIndex, int scenarioIndex,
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
}
