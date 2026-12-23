package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.writer.GherkinWriter;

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

    final DocumentState state;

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

    GherkinDocument wrap(DocumentState updated) {
        return updated == state ? this : new GherkinDocument(updated);
    }

}
