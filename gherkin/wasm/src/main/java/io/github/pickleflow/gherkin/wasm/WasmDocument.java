package io.github.pickleflow.gherkin.wasm;

import io.github.pickleflow.gherkin.edit.BackgroundEdit;
import io.github.pickleflow.gherkin.edit.ExamplesEdit;
import io.github.pickleflow.gherkin.edit.GherkinDocument;
import io.github.pickleflow.gherkin.edit.RuleEdit;
import io.github.pickleflow.gherkin.edit.ScenarioEdit;
import io.github.pickleflow.gherkin.edit.StepEdit;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSArray;

import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Immutable {@link GherkinDocument} handle exported to JavaScript by {@link GherkinSession#document(String)} and wrapped
 * with a fluent handle API in {@code pickleflow-gherkin.mjs}.
 *
 * @since 0.1.0
 */
public final class WasmDocument {

    private final GherkinDocument doc;

    WasmDocument(GherkinDocument doc) {
        this.doc = Objects.requireNonNull(doc, "doc");
    }

    /**
     * @return the current document text
     */
    @JSExport
    public String text() {
        return doc.text();
    }

    /**
     * @return minimal sorted, non-overlapping {@code { offset, end, replacement }} edits from the original text
     */
    @JSExport
    public JSArray<@Nullable JSObject> edits() {
        return JsData.toJsArray(SyntaxMapper.textEdits(doc.edits()));
    }

    /**
     * @param query PickleFlow Query Language expression
     * @return matching scenario coordinates {@code { feature, rule, scenario }} in document order
     */
    @JSExport
    public JSArray<@Nullable JSObject> matchingScenarios(String query) {
        return JsData.toJsArray(ModelMapper.scenarioMatches(doc.matchingScenarios(Objects.requireNonNull(query, "query"))));
    }

    // ── Selector resolution & validation ──────────────────────────────────────

    /**
     * Finds the feature a JavaScript selector names.
     *
     * @param selector an index, or a name, as the JavaScript handles take them
     * @return the index it selects
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public int resolveFeature(@Nullable JSObject selector) {
        return resolveIndex(doc.tree().root().nodes(NodeKind.FEATURE), selector, "feature");
    }

    /**
     * Finds the rule of a feature a JavaScript selector names.
     *
     * @param featureIndex the feature's index in the document
     * @param selector     an index, or a name, as the JavaScript handles take them
     * @return the index it selects
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public int resolveRule(int featureIndex, @Nullable JSObject selector) {
        return resolveIndex(featureNode(featureIndex).nodes(NodeKind.RULE), selector, "rule");
    }

    /**
     * Finds the scenario a JavaScript selector names, in a rule or, with no rule, in the feature.
     *
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param selector     an index, or a name, as the JavaScript handles take them
     * @return the index it selects
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public int resolveScenario(int featureIndex, int ruleIndex, @Nullable JSObject selector) {
        return resolveIndex(scenarioContainerNode(featureIndex, ruleIndex).nodes(NodeKind.SCENARIO), selector,
                "scenario");
    }

    /**
     * Finds the Examples of a scenario a JavaScript selector names.
     *
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param selector      an index, or a name, as the JavaScript handles take them
     * @return the index it selects
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public int resolveExamples(int featureIndex, int ruleIndex, int scenarioIndex, @Nullable JSObject selector) {
        SyntaxNode scenario = childAt(scenarioContainerNode(featureIndex, ruleIndex), NodeKind.SCENARIO,
                scenarioIndex, "scenario");
        return resolveIndex(scenario.nodes(NodeKind.EXAMPLES), selector, "examples");
    }

    /**
     * Checks that the feature, or the rule, has a Background, so an edit of it fails before its callback runs.
     *
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public void checkBackground(int featureIndex, int ruleIndex) {
        backgroundNode(featureIndex, ruleIndex);
    }

    /**
     * Checks that the step exists, so an edit of it fails before its callback runs.
     *
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature, or {@code -1} for the Background
     * @param stepIndex     the step's index
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public void checkStep(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex) {
        SyntaxNode container = scenarioIndex < 0
                ? backgroundNode(featureIndex, ruleIndex)
                : childAt(scenarioContainerNode(featureIndex, ruleIndex), NodeKind.SCENARIO,
                        scenarioIndex, "scenario");
        childAt(container, NodeKind.STEP, stepIndex, "step");
    }

    // ── Feature edits ─────────────────────────────────────────────────────────

    /**
     * @param featureIndex the feature's index in the document
     * @param name         the new name
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument renameFeature(int featureIndex, String name) {
        return new WasmDocument(doc.editFeature(featureIndex, f -> f.rename(name)));
    }

    /**
     * @param selector an index, or a name, as the JavaScript handles take them
     * @return the edited document
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public WasmDocument removeFeature(@Nullable JSObject selector) {
        int index = resolveFeature(selector);
        return new WasmDocument(doc.removeFeature(index));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param tag          a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addFeatureTag(int featureIndex, @Nullable JSObject tag) {
        return new WasmDocument(doc.editFeature(featureIndex, f -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? f.addTag(text) : f.addTag(ModelMapper.parseTagObject(raw));
        }));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param tag          a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument putFeatureTag(int featureIndex, @Nullable JSObject tag) {
        return new WasmDocument(doc.editFeature(featureIndex, f -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? f.putTag(text) : f.putTag(ModelMapper.parseTagObject(raw));
        }));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param name         the tag's name, with or without {@code @}
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeFeatureTag(int featureIndex, String name) {
        return new WasmDocument(doc.editFeature(featureIndex, f -> f.removeTag(name)));
    }

    // ── Rule edits ────────────────────────────────────────────────────────────

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param name         the new name
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument renameRule(int featureIndex, int ruleIndex, String name) {
        return editRuleAt(featureIndex, ruleIndex, r -> r.rename(name));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param selector     an index, or a name, as the JavaScript handles take them
     * @return the edited document
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public WasmDocument removeRule(int featureIndex, @Nullable JSObject selector) {
        int index = resolveRule(featureIndex, selector);
        return new WasmDocument(doc.editFeature(featureIndex, f -> f.removeRule(index)));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param tag          a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addRuleTag(int featureIndex, int ruleIndex, @Nullable JSObject tag) {
        return editRuleAt(featureIndex, ruleIndex, r -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? r.addTag(text) : r.addTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param tag          a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument putRuleTag(int featureIndex, int ruleIndex, @Nullable JSObject tag) {
        return editRuleAt(featureIndex, ruleIndex, r -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? r.putTag(text) : r.putTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param name         the tag's name, with or without {@code @}
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeRuleTag(int featureIndex, int ruleIndex, String name) {
        return editRuleAt(featureIndex, ruleIndex, r -> r.removeTag(name));
    }

    // ── Background edits ──────────────────────────────────────────────────────

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param name         the new name
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument renameBackground(int featureIndex, int ruleIndex, String name) {
        return editBackgroundAt(featureIndex, ruleIndex, b -> b.rename(name));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param stepOrKeyword a step object, or the keyword of a step to write
     * @param text          the step's text when {@code stepOrKeyword} is a keyword
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addBackgroundStep(int featureIndex, int ruleIndex, @Nullable JSObject stepOrKeyword,
                                          @Nullable String text) {
        return editBackgroundAt(featureIndex, ruleIndex,
                b -> b.addStep(ModelMapper.parseStep(JsData.argument(stepOrKeyword), text)));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param stepIndex    the step's index
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeBackgroundStep(int featureIndex, int ruleIndex, int stepIndex) {
        return editBackgroundAt(featureIndex, ruleIndex, b -> b.removeStep(stepIndex));
    }

    // ── Scenario edits ────────────────────────────────────────────────────────

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param name          the new name
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument renameScenario(int featureIndex, int ruleIndex, int scenarioIndex, String name) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.rename(name));
    }

    /**
     * @param featureIndex the feature's index in the document
     * @param ruleIndex    the rule's index in the feature, or {@code -1} for the feature itself
     * @param selector     an index, or a name, as the JavaScript handles take them
     * @return the edited document
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public WasmDocument removeScenario(int featureIndex, int ruleIndex, @Nullable JSObject selector) {
        int index = resolveScenario(featureIndex, ruleIndex, selector);
        if (ruleIndex < 0) {
            return new WasmDocument(doc.editFeature(featureIndex, f -> f.removeScenario(index)));
        }
        return editRuleAt(featureIndex, ruleIndex, r -> r.removeScenario(index));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param tag           a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addScenarioTag(int featureIndex, int ruleIndex, int scenarioIndex, @Nullable JSObject tag) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? s.addTag(text) : s.addTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param tag           a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument putScenarioTag(int featureIndex, int ruleIndex, int scenarioIndex, @Nullable JSObject tag) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? s.putTag(text) : s.putTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param name          the tag's name, with or without {@code @}
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeScenarioTag(int featureIndex, int ruleIndex, int scenarioIndex, String name) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.removeTag(name));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepOrKeyword a step object, or the keyword of a step to write
     * @param text          the step's text when {@code stepOrKeyword} is a keyword
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addScenarioStep(int featureIndex, int ruleIndex, int scenarioIndex,
                                        @Nullable JSObject stepOrKeyword, @Nullable String text) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex,
                s -> s.addStep(ModelMapper.parseStep(JsData.argument(stepOrKeyword), text)));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeScenarioStep(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.removeStep(stepIndex));
    }

    // ── Step edits (shared between Background and Scenario) ───────────────────

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @param keyword       the keyword as written, such as {@code And}
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument setStepKeyword(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex,
                                       String keyword) {
        return editStepAt(featureIndex, ruleIndex, scenarioIndex, stepIndex, st -> st.setKeyword(keyword));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @param text          the step's text
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument setStepText(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex, String text) {
        return editStepAt(featureIndex, ruleIndex, scenarioIndex, stepIndex, st -> st.setText(text));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @param row           the row's index
     * @param column        the column's index
     * @param value         the cell's new text
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument setStepCell(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex,
                                    int row, int column, String value) {
        return editStepAt(featureIndex, ruleIndex, scenarioIndex, stepIndex, st -> st.setCell(row, column, value));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @param cells         the new row's cells
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addStepRow(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex,
                                   @Nullable JSObject cells) {
        return editStepAt(featureIndex, ruleIndex, scenarioIndex, stepIndex,
                st -> st.addRow(Plain.asStringList(JsData.argument(cells), "'cells'")));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param stepIndex     the step's index
     * @param row           the row's index
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeStepRow(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex, int row) {
        return editStepAt(featureIndex, ruleIndex, scenarioIndex, stepIndex, st -> st.removeRow(row));
    }

    // ── Examples edits ────────────────────────────────────────────────────────

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param name          the new name
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument renameExamples(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                       String name) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex, ex -> ex.rename(name));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param selector      an index, or a name, as the JavaScript handles take them
     * @return the edited document
     * @throws GherkinException        if a coordinate or selector names nothing in the document
     * @throws IllegalArgumentException if the selector is neither an index nor a name
     */
    @JSExport
    public WasmDocument removeExamples(int featureIndex, int ruleIndex, int scenarioIndex,
                                       @Nullable JSObject selector) {
        int index = resolveExamples(featureIndex, ruleIndex, scenarioIndex, selector);
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.removeExamples(index));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param tag           a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addExamplesTag(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                       @Nullable JSObject tag) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex, ex -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? ex.addTag(text) : ex.addTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param tag           a tag as text, such as {@code @smoke}, or as an object of its name and attributes
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument putExamplesTag(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                       @Nullable JSObject tag) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex, ex -> {
            Object raw = JsData.argument(tag);
            return raw instanceof String text ? ex.putTag(text) : ex.putTag(ModelMapper.parseTagObject(raw));
        });
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param name          the tag's name, with or without {@code @}
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeExamplesTag(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                          String name) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex, ex -> ex.removeTag(name));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param row           the data row's index, not counting the header
     * @param column        the column's index
     * @param value         the cell's new text
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument setExamplesCell(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                        int row, int column, String value) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
                ex -> ex.setCell(row, column, value));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param cells         the new row's cells, one per column
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument addExamplesRow(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                       @Nullable JSObject cells) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
                ex -> ex.addRow(Plain.asStringList(JsData.argument(cells), "'cells'")));
    }

    /**
     * @param featureIndex  the feature's index in the document
     * @param ruleIndex     the rule's index in the feature, or {@code -1} for the feature itself
     * @param scenarioIndex the scenario's index in its rule or feature
     * @param examplesIndex the Examples' index in the scenario
     * @param row           the data row's index, not counting the header
     * @return the edited document
     * @throws GherkinException if a coordinate names nothing in the document
     */
    @JSExport
    public WasmDocument removeExamplesRow(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                          int row) {
        return editExamplesAt(featureIndex, ruleIndex, scenarioIndex, examplesIndex, ex -> ex.removeRow(row));
    }

    // ── Internal dispatch helpers ─────────────────────────────────────────────

    private WasmDocument editRuleAt(int featureIndex, int ruleIndex, UnaryOperator<RuleEdit> edit) {
        return new WasmDocument(doc.editFeature(featureIndex, f -> f.editRule(ruleIndex, edit)));
    }

    private WasmDocument editBackgroundAt(int featureIndex, int ruleIndex,
                                          UnaryOperator<BackgroundEdit> edit) {
        if (ruleIndex < 0) {
            return new WasmDocument(doc.editFeature(featureIndex, f -> f.editBackground(edit)));
        }
        return editRuleAt(featureIndex, ruleIndex, r -> r.editBackground(edit));
    }

    private WasmDocument editScenarioAt(int featureIndex, int ruleIndex, int scenarioIndex,
                                        UnaryOperator<ScenarioEdit> edit) {
        if (ruleIndex < 0) {
            return new WasmDocument(doc.editFeature(featureIndex, f -> f.editScenario(scenarioIndex, edit)));
        }
        return editRuleAt(featureIndex, ruleIndex, r -> r.editScenario(scenarioIndex, edit));
    }

    private WasmDocument editStepAt(int featureIndex, int ruleIndex, int scenarioIndex, int stepIndex,
                                    UnaryOperator<StepEdit> edit) {
        if (scenarioIndex < 0) {
            return editBackgroundAt(featureIndex, ruleIndex, b -> b.editStep(stepIndex, edit));
        }
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.editStep(stepIndex, edit));
    }

    private WasmDocument editExamplesAt(int featureIndex, int ruleIndex, int scenarioIndex, int examplesIndex,
                                        UnaryOperator<ExamplesEdit> edit) {
        return editScenarioAt(featureIndex, ruleIndex, scenarioIndex, s -> s.editExamples(examplesIndex, edit));
    }

    private SyntaxNode featureNode(int featureIndex) {
        return childAt(doc.tree().root(), NodeKind.FEATURE, featureIndex, "feature");
    }

    private SyntaxNode scenarioContainerNode(int featureIndex, int ruleIndex) {
        SyntaxNode feature = featureNode(featureIndex);
        return ruleIndex < 0 ? feature : childAt(feature, NodeKind.RULE, ruleIndex, "rule");
    }

    private SyntaxNode backgroundNode(int featureIndex, int ruleIndex) {
        SyntaxNode container = scenarioContainerNode(featureIndex, ruleIndex);
        SyntaxNode bg = container.node(NodeKind.BACKGROUND);
        if (bg == null) {
            throw new GherkinException(ruleIndex < 0 ? "Feature has no background" : "Rule has no background");
        }
        return bg;
    }

    private static SyntaxNode childAt(SyntaxNode parent, NodeKind kind, int index, String label) {
        List<SyntaxNode> nodes = parent.nodes(kind);
        if (index < 0 || index >= nodes.size()) {
            throw new GherkinException("No " + label + " at index " + index);
        }
        return nodes.get(index);
    }

    private static int resolveIndex(List<SyntaxNode> nodes, @Nullable JSObject selector, String label) {
        List<String> names = nodes.stream().map(node -> {
            SyntaxToken token = node.token(TokenKind.NAME);
            return token != null ? token.text() : "";
        }).toList();
        return ModelMapper.resolveIndex(names, JsData.argument(selector), label);
    }
}
