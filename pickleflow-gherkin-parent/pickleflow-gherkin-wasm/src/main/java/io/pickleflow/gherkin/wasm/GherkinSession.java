package io.pickleflow.gherkin.wasm;

import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSArray;

/**
 * A stateless, immutable PickleFlow session bound to one {@link GherkinVocabulary}: safe to call on any number of open
 * files in any order. It only converts JavaScript arguments and results; {@code PlainSession} does the work.
 *
 * @since 0.1.0
 */
public final class GherkinSession {

    private final PlainSession core;

    GherkinSession(Vocabularies.Reading reading, boolean strictTags, boolean allowFlags,
                   @Nullable String strictTagsSeverity) {
        this.core = new PlainSession(reading, strictTags, allowFlags, strictTagsSeverity);
    }

    /**
     * @return any problems reported when reading this session's vocabulary
     */
    @JSExport
    public JSArray<@Nullable JSObject> vocabularyProblems() {
        return JsData.toJsArray(core.vocabularyProblems());
    }

    /**
     * @return this session's normalized vocabulary in format version 1
     */
    @JSExport
    public @Nullable JSObject vocabulary() {
        return JsData.toJs(core.vocabulary());
    }

    /**
     * @param name a tag name, with or without {@code @}, in any case, or an alias
     * @return the matching {@link TagType} matching the vocabulary schema, or {@code null}
     */
    @JSExport
    public @Nullable JSObject tagType(String name) {
        return JsData.toJs(core.tagType(name));
    }

    /**
     * Parses {@code text} once and computes all editor analyses for it.
     *
     * @param text Gherkin text, valid or broken
     * @return diagnostics, highlights, outline, DocStrings, value spans and outline parameters
     */
    @JSExport
    public JSObject analyze(String text) {
        return JsData.toJsObject(core.analyze(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return syntax, meta-tag, outline and lint diagnostics
     */
    @JSExport
    public JSArray<@Nullable JSObject> diagnostics(String text) {
        return JsData.toJsArray(core.diagnostics(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return non-overlapping syntax highlight runs
     */
    @JSExport
    public JSArray<@Nullable JSObject> highlights(String text) {
        return JsData.toJsArray(core.highlights(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return document symbols, folds and run targets
     */
    @JSExport
    public JSObject outline(String text) {
        return JsData.toJsObject(core.outline(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return DocString injections and content offsets
     */
    @JSExport
    public JSArray<@Nullable JSObject> docStrings(String text) {
        return JsData.toJsArray(core.docStrings(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return placeholder and expression spans
     */
    @JSExport
    public JSArray<@Nullable JSObject> values(String text) {
        return JsData.toJsArray(core.values(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return Scenario Outline parameters
     */
    @JSExport
    public JSArray<@Nullable JSObject> parameters(String text) {
        return JsData.toJsArray(core.parameters(text));
    }

    /**
     * @param text Gherkin text
     * @param line 1-based line number
     * @return indentation level for that line
     */
    @JSExport
    public int indentOf(String text, int line) {
        return core.indentOf(text, line);
    }

    /**
     * @param text Gherkin text
     * @param line 1-based line number
     * @return indentation level for a new line inserted after {@code line}
     */
    @JSExport
    public int indentAfter(String text, int line) {
        return core.indentAfter(text, line);
    }

    /**
     * @param text   Gherkin text
     * @param offset UTF-16 character offset of the cursor
     * @return tag completion context, or {@code null} if outside a tag
     */
    @JSExport
    public @Nullable JSObject tagContext(String text, int offset) {
        return JsData.toJs(core.tagContext(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset UTF-16 character offset of the cursor
     * @return enclosing outline context (parameters and columns), or {@code null} if not in an outline
     */
    @JSExport
    public @Nullable JSObject outlineContext(String text, int offset) {
        return JsData.toJs(core.outlineContext(text, offset));
    }

    /**
     * Returns shared completion candidates at {@code offset}.
     *
     * @param text   Gherkin text, valid or broken
     * @param offset 0-based UTF-16 character offset of the cursor
     * @return completion items with replacement {@code [offset, end)}
     */
    @JSExport
    public JSArray<@Nullable JSObject> complete(String text, int offset) {
        return JsData.toJsArray(core.complete(text, offset));
    }

    /**
     * Returns hover documentation at {@code offset}, or {@code null} when nothing has hover information there.
     *
     * @param text   Gherkin text, valid or broken
     * @param offset 0-based UTF-16 character offset
     * @return hover information or {@code null}
     */
    @JSExport
    public @Nullable JSObject hover(String text, int offset) {
        return JsData.toJs(core.hover(text, offset));
    }

    /**
     * Returns portable quick fixes across {@code text}'s diagnostics, in diagnostic order.
     *
     * @param text Gherkin text, valid or broken
     * @return quick fixes with surgical {@code edits}
     */
    @JSExport
    public JSArray<@Nullable JSObject> quickFixes(String text) {
        return JsData.toJsArray(core.quickFixes(text));
    }

    /**
     * @param text    Gherkin text, valid or broken
     * @param options optional formatting options
     * @return the formatted Gherkin text
     */
    @JSExport
    public String format(String text, @Nullable JSObject options) {
        return core.format(text, JsData.argument(options));
    }

    /**
     * @param text valid Gherkin text
     * @return parsed features as plain JS objects
     */
    @JSExport
    public JSArray<@Nullable JSObject> parse(String text) {
        return JsData.toJsArray(core.parseFeatures(text));
    }

    /**
     * Expands Scenario Outlines and optionally interpolates placeholders/expressions using {@code variables}.
     *
     * @param text      valid Gherkin text
     * @param variables optional plain JS object of variable values
     * @return expanded (and resolved when variables are given) features
     */
    @JSExport
    public JSArray<@Nullable JSObject> expand(String text, @Nullable JSObject variables) {
        return JsData.toJsArray(core.expand(text, JsData.argument(variables)));
    }

    /**
     * @param text       valid Gherkin text
     * @param expression query expression (e.g. {@code "@smoke and not @wip"})
     * @return matching scenarios
     */
    @JSExport
    public JSArray<@Nullable JSObject> query(String text, String expression) {
        return JsData.toJsArray(core.query(text, expression));
    }

    /**
     * @param text  source text
     * @param edits array of non-overlapping {@code { offset, end, replacement }} edits
     * @return updated text
     */
    @JSExport
    public String applyEdits(String text, @Nullable JSObject edits) {
        return core.applyEdits(text, JsData.argument(edits));
    }

    /**
     * Parses {@code text} into an immutable, surgical-edit document handle.
     *
     * @param text Gherkin text
     * @return editable document handle
     */
    @JSExport
    public WasmDocument document(String text) {
        return new WasmDocument(core.document(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return inlay hints for matched step parameters and inherited tags
     */
    @JSExport
    public JSArray<@Nullable JSObject> inlayHints(String text) {
        return JsData.toJsArray(core.inlayHints(text));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return spellcheckable prose ranges excluding tags, placeholders, expressions, and outline parameters
     */
    @JSExport
    public JSArray<@Nullable JSObject> proseRanges(String text) {
        return JsData.toJsArray(core.proseRanges(text));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset
     * @return matching header declarations and {@code <placeholder>} usages, or {@code null}
     */
    @JSExport
    public @Nullable JSObject outlineReferences(String text, int offset) {
        return JsData.toJs(core.outlineReferences(text, offset));
    }

    /**
     * @param text    Gherkin text
     * @param offset  0-based UTF-16 offset on an outline parameter or header column
     * @param newName new column name
     * @return replacement edits renaming every declaration and usage
     */
    @JSExport
    public JSArray<@Nullable JSObject> renameOutlineColumn(String text, int offset, String newName) {
        return JsData.toJsArray(core.renameOutlineColumn(text, offset, newName));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a step
     * @return language-neutral step skeleton, or {@code null}
     */
    @JSExport
    public @Nullable JSObject stepSnippet(String text, int offset) {
        return JsData.toJs(core.stepSnippet(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return single edit formatting the table at {@code offset}, or {@code null}
     */
    @JSExport
    public @Nullable JSObject formatTableAt(String text, int offset) {
        return JsData.toJs(core.formatTableAt(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return next editable cell position, or {@code null}
     */
    @JSExport
    public @Nullable JSObject nextTableCell(String text, int offset) {
        return JsData.toJs(core.nextTableCell(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return previous editable cell position, or {@code null}
     */
    @JSExport
    public @Nullable JSObject previousTableCell(String text, int offset) {
        return JsData.toJs(core.previousTableCell(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return insertion edit for a blank row after the row at {@code offset}, or {@code null}
     */
    @JSExport
    public @Nullable JSObject insertTableRow(String text, int offset) {
        return JsData.toJs(core.insertTableRow(text, offset));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @param header header name for the new column
     * @return edit inserting a column and formatting the table, or {@code null}
     */
    @JSExport
    public @Nullable JSObject insertTableColumn(String text, int offset, String header) {
        return JsData.toJs(core.insertTableColumn(text, offset, header));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a regular scenario
     * @return edit converting the scenario to a Scenario Outline, or {@code null}
     */
    @JSExport
    public @Nullable JSObject convertToOutline(String text, int offset) {
        return JsData.toJs(core.convertToOutline(text, offset));
    }

    /**
     * @param pattern              step pattern string
     * @param patternKind          {@code "EXPRESSION"} or {@code "REGEX"} (defaults to {@code "EXPRESSION"})
     * @param methodParameterCount number of parameters of the step method, or negative to skip the count check
     * @return highlights and validation issues for {@code pattern}
     */
    @JSExport
    public JSObject analyzeStepExpression(String pattern, @Nullable String patternKind, int methodParameterCount) {
        return JsData.toJsObject(core.analyzeStepExpression(pattern, patternKind, methodParameterCount));
    }

    /**
     * @param pattern step pattern string
     * @param offset  0-based UTF-16 offset inside {@code pattern}
     * @return parameter type completion candidates
     */
    @JSExport
    public JSArray<@Nullable JSObject> completeStepExpression(String pattern, int offset) {
        return JsData.toJsArray(core.completeStepExpression(pattern, offset));
    }

    /**
     * @param query PickleFlow tag query string
     * @return highlights and syntax/schema validation issues
     */
    @JSExport
    public JSObject analyzeQuery(String query) {
        return JsData.toJsObject(core.analyzeQuery(query));
    }

    /**
     * @param query  PickleFlow tag query string
     * @param offset 0-based UTF-16 cursor offset
     * @return context-aware query completions
     */
    @JSExport
    public JSArray<@Nullable JSObject> completeQuery(String query, int offset) {
        return JsData.toJsArray(core.completeQuery(query, offset));
    }

    /**
     * @param text  Gherkin text
     * @param query PickleFlow tag query string
     * @return matching scenarios in document order
     */
    @JSExport
    public JSArray<@Nullable JSObject> matchingScenarios(String text, String query) {
        return JsData.toJsArray(core.matchingScenarios(text, query));
    }

    /**
     * @param text       Gherkin text
     * @param oldTagName previous tag name
     * @param newTagName replacement tag name
     * @return replacement edits renaming every matching tag
     */
    @JSExport
    public JSArray<@Nullable JSObject> renameTag(String text, String oldTagName, String newTagName) {
        return JsData.toJsArray(core.renameTag(text, oldTagName, newTagName));
    }

    /**
     * @param text         Gherkin text
     * @param tagName      target tag name
     * @param oldAttribute previous attribute key
     * @param newAttribute replacement attribute key
     * @return replacement edits renaming every matching explicit attribute key
     */
    @JSExport
    public JSArray<@Nullable JSObject> renameTagAttribute(String text, String tagName, String oldAttribute,
                                                          String newAttribute) {
        return JsData.toJsArray(core.renameTagAttribute(text, tagName, oldAttribute, newAttribute));
    }
}
