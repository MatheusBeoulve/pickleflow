package io.pickleflow.gherkin.wasm;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.edit.GherkinDocument;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Hovers;
import io.pickleflow.gherkin.syntax.Indentation;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TagRenames;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSArray;
import org.teavm.jso.core.JSMapLike;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A stateless, immutable PickleFlow session bound to one {@link GherkinVocabulary}: safe to call on any number of open
 * files in any order.
 *
 * @since 0.1.0
 */
public final class GherkinSession {

    private final GherkinVocabulary vocabulary;
    private final List<VocabularyProblem> vocabularyProblems;
    private final GherkinLanguage language;
    private final Gherkin gherkin;

    GherkinSession(Vocabularies.Reading reading, boolean strictTags, boolean allowFlags,
                   @Nullable String strictTagsSeverity) {
        this.vocabulary = reading.vocabulary();
        this.vocabularyProblems = reading.problems();
        GherkinLanguage.Builder langBuilder = GherkinLanguage.builder()
                .vocabulary(vocabulary);
        if (strictTags) {
            Diagnostic.Severity severity = "WARNING".equalsIgnoreCase(strictTagsSeverity)
                    ? Diagnostic.Severity.WARNING
                    : Diagnostic.Severity.ERROR;
            langBuilder.strictTags(allowFlags, severity);
        }
        this.language = langBuilder.build();
        this.gherkin = DefaultGherkin.builder().vocabulary(vocabulary).build();
    }

    /**
     * @return any problems reported when reading this session's vocabulary
     */
    @JSExport
    public JSArray<@Nullable JSObject> vocabularyProblems() {
        return SyntaxMapper.vocabularyProblems(vocabularyProblems);
    }

    /**
     * @return this session's normalized vocabulary in format version 1
     */
    @JSExport
    public @Nullable JSObject vocabulary() {
        return JsData.toJs(Vocabularies.write(vocabulary));
    }

    /**
     * @param name a tag name, with or without {@code @}, in any case, or an alias
     * @return the matching {@link TagType} matching the vocabulary schema, or {@code null}
     */
    @JSExport
    public @Nullable JSObject tagType(String name) {
        TagType found = vocabulary.tagType(Objects.requireNonNull(name, "name")).orElse(null);
        if (found == null) {
            return null;
        }
        GherkinVocabulary single = GherkinVocabulary.builder().tagTypes(List.of(found)).build();
        Object list = Vocabularies.write(single).get("tagTypes");
        if (list instanceof List<?> tagTypes && !tagTypes.isEmpty()) {
            return JsData.toJs(tagTypes.get(0));
        }
        return null;
    }

    /**
     * Parses {@code text} once and computes all editor analyses for it.
     *
     * @param text Gherkin text, valid or broken
     * @return diagnostics, highlights, outline, DocStrings, value spans and outline parameters
     */
    @JSExport
    public JSObject analyze(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        JSMapLike<@Nullable JSObject> out = JsData.object();
        JsData.put(out, "diagnostics", SyntaxMapper.diagnostics(tree, language.diagnostics(tree)));
        JsData.put(out, "highlights", SyntaxMapper.highlights(language.highlights(tree)));
        JsData.put(out, "outline", SyntaxMapper.outline(tree));
        JsData.put(out, "docStrings", SyntaxMapper.docStrings(language.docStrings(tree)));
        JsData.put(out, "values", SyntaxMapper.values(language.values(tree), vocabulary.valueSyntax()));
        JsData.put(out, "parameters", SyntaxMapper.parameters(language.parameters(tree)));
        return out;
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return syntax, meta-tag, outline and lint diagnostics
     */
    @JSExport
    public JSArray<@Nullable JSObject> diagnostics(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.diagnostics(tree, language.diagnostics(tree));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return non-overlapping syntax highlight runs
     */
    @JSExport
    public JSArray<@Nullable JSObject> highlights(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.highlights(language.highlights(tree));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return document symbols, folds and run targets
     */
    @JSExport
    public JSObject outline(String text) {
        return SyntaxMapper.outline(language.parse(Objects.requireNonNull(text, "text")));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return DocString injections and content offsets
     */
    @JSExport
    public JSArray<@Nullable JSObject> docStrings(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.docStrings(language.docStrings(tree));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return placeholder and expression spans
     */
    @JSExport
    public JSArray<@Nullable JSObject> values(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.values(language.values(tree), vocabulary.valueSyntax());
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return Scenario Outline parameters
     */
    @JSExport
    public JSArray<@Nullable JSObject> parameters(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.parameters(language.parameters(tree));
    }

    /**
     * @param text Gherkin text
     * @param line 1-based line number
     * @return indentation level for that line
     */
    @JSExport
    public int indentOf(String text, int line) {
        return Indentation.of(language.parse(Objects.requireNonNull(text, "text")), line);
    }

    /**
     * @param text Gherkin text
     * @param line 1-based line number
     * @return indentation level for a new line inserted after {@code line}
     */
    @JSExport
    public int indentAfter(String text, int line) {
        return Indentation.after(language.parse(Objects.requireNonNull(text, "text")), line);
    }

    /**
     * @param text   Gherkin text
     * @param offset UTF-16 character offset of the cursor
     * @return tag completion context, or {@code null} if outside a tag
     */
    @JSExport
    public @Nullable JSObject tagContext(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TagContext context = TagContext.at(tree, offset).orElse(null);
        return context != null ? SyntaxMapper.tagContext(context) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset UTF-16 character offset of the cursor
     * @return enclosing outline context (parameters and columns), or {@code null} if not in an outline
     */
    @JSExport
    public @Nullable JSObject outlineContext(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        SyntaxNode outline = ScenarioOutlines.at(tree, offset).orElse(null);
        return outline != null ? SyntaxMapper.outlineContext(tree, outline) : null;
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
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.completions(language.complete(tree, offset));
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
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        Hovers.Hover found = language.hover(tree, offset).orElse(null);
        return found != null ? SyntaxMapper.hover(tree, found) : null;
    }

    /**
     * Returns portable quick fixes across {@code text}'s diagnostics, in diagnostic order.
     *
     * @param text Gherkin text, valid or broken
     * @return quick fixes with surgical {@code edits}
     */
    @JSExport
    public JSArray<@Nullable JSObject> quickFixes(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.quickFixes(tree, language.quickFixes(tree));
    }

    /**
     * @param text    Gherkin text, valid or broken
     * @param options optional formatting options
     * @return the formatted Gherkin text
     */
    @JSExport
    public String format(String text, @Nullable JSObject options) {
        String source = Objects.requireNonNull(text, "text");
        GherkinFormatter.Options resolved = ModelMapper.parseFormatOptions(options, source);
        return language.format(language.parse(source), resolved);
    }

    /**
     * @param text valid Gherkin text
     * @return parsed features as plain JS objects
     */
    @JSExport
    public JSArray<@Nullable JSObject> parse(String text) {
        return ModelMapper.features(gherkin.parse(Objects.requireNonNull(text, "text"), null));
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
        List<Feature> expanded = gherkin.parse(Objects.requireNonNull(text, "text"), null).stream()
                .map(gherkin::expand)
                .toList();
        if (JsData.isPlainObject(variables)) {
            Object raw = JsData.fromJs(variables);
            if (raw instanceof Map<?, ?> map) {
                Map<String, @Nullable Object> values = new LinkedHashMap<>();
                map.forEach((key, value) -> values.put(String.valueOf(key), value));
                ExpressionContext context = new ExpressionContext() {
                    @Override
                    public Optional<Object> variable(String name) {
                        return Optional.ofNullable(values.get(name));
                    }

                    @Override
                    public Optional<Object> bean(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public boolean restricted() {
                        return true;
                    }
                };
                var interpolator = gherkin.interpolator();
                expanded = expanded.stream()
                        .map(feature -> interpolator.resolve(feature, context))
                        .toList();
            }
        }
        return ModelMapper.features(expanded);
    }

    /**
     * @param text       valid Gherkin text
     * @param expression query expression (e.g. {@code "@smoke and not @wip"})
     * @return matching scenarios
     */
    @JSExport
    public JSArray<@Nullable JSObject> query(String text, String expression) {
        List<Feature> features = gherkin.parse(Objects.requireNonNull(text, "text"), null);
        return ModelMapper.scenarios(gherkin.scenarios(features, Objects.requireNonNull(expression, "expression")));
    }

    /**
     * @param text  source text
     * @param edits array of non-overlapping {@code { offset, end, replacement }} edits
     * @return updated text
     */
    @JSExport
    public String applyEdits(String text, @Nullable JSObject edits) {
        return ModelMapper.applyTextEdits(Objects.requireNonNull(text, "text"), edits);
    }

    /**
     * Parses {@code text} into an immutable, surgical-edit document handle.
     *
     * @param text Gherkin text
     * @return editable document handle
     */
    @JSExport
    public WasmDocument document(String text) {
        return new WasmDocument(GherkinDocument.parse(Objects.requireNonNull(text, "text"), gherkin));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return inlay hints for matched step parameters and inherited tags
     */
    @JSExport
    public JSArray<@Nullable JSObject> inlayHints(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.inlayHints(tree, language.inlayHints(tree));
    }

    /**
     * @param text Gherkin text, valid or broken
     * @return spellcheckable prose ranges excluding tags, placeholders, expressions, and outline parameters
     */
    @JSExport
    public JSArray<@Nullable JSObject> proseRanges(String text) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.proseRanges(tree, language.proseRanges(tree));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset
     * @return matching header declarations and {@code <placeholder>} usages, or {@code null}
     */
    @JSExport
    public @Nullable JSObject outlineReferences(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        ScenarioOutlines.PlaceholderReferences refs = language.outlineReferencesAt(tree, offset).orElse(null);
        return refs != null ? SyntaxMapper.placeholderReferences(tree, refs) : null;
    }

    /**
     * @param text    Gherkin text
     * @param offset  0-based UTF-16 offset on an outline parameter or header column
     * @param newName new column name
     * @return replacement edits renaming every declaration and usage
     */
    @JSExport
    public JSArray<@Nullable JSObject> renameOutlineColumn(String text, int offset, String newName) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        ScenarioOutlines.PlaceholderReferences refs = language.outlineReferencesAt(tree, offset).orElse(null);
        if (refs == null) {
            return JsData.array(0);
        }
        return ModelMapper.textEdits(refs.renameEdits(Objects.requireNonNull(newName, "newName")));
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a step
     * @return language-neutral step skeleton, or {@code null}
     */
    @JSExport
    public @Nullable JSObject stepSnippet(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        StepSnippets.Skeleton skeleton = language.stepSnippetAt(tree, offset).orElse(null);
        return skeleton != null ? SyntaxMapper.stepSkeleton(skeleton) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return single edit formatting the table at {@code offset}, or {@code null}
     */
    @JSExport
    public @Nullable JSObject formatTableAt(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TextEdit edit = TableEdits.formatTableAt(tree, offset).orElse(null);
        return edit != null ? SyntaxMapper.textEdit(edit) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return next editable cell position, or {@code null}
     */
    @JSExport
    public @Nullable JSObject nextTableCell(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TableEdits.CellPosition cell = TableEdits.nextCell(tree, offset).orElse(null);
        return cell != null ? SyntaxMapper.cellPosition(tree, cell) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return previous editable cell position, or {@code null}
     */
    @JSExport
    public @Nullable JSObject previousTableCell(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TableEdits.CellPosition cell = TableEdits.previousCell(tree, offset).orElse(null);
        return cell != null ? SyntaxMapper.cellPosition(tree, cell) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @return insertion edit for a blank row after the row at {@code offset}, or {@code null}
     */
    @JSExport
    public @Nullable JSObject insertTableRow(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TextEdit edit = TableEdits.insertRowAfter(tree, offset).orElse(null);
        return edit != null ? SyntaxMapper.textEdit(edit) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a table
     * @param header header name for the new column
     * @return edit inserting a column and formatting the table, or {@code null}
     */
    @JSExport
    public @Nullable JSObject insertTableColumn(String text, int offset, String header) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TextEdit edit = TableEdits.insertColumnAfter(tree, offset, Objects.requireNonNull(header, "header"))
                .orElse(null);
        return edit != null ? SyntaxMapper.textEdit(edit) : null;
    }

    /**
     * @param text   Gherkin text
     * @param offset 0-based UTF-16 offset inside a regular scenario
     * @return edit converting the scenario to a Scenario Outline, or {@code null}
     */
    @JSExport
    public @Nullable JSObject convertToOutline(String text, int offset) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        TextEdit edit = TableEdits.convertToOutline(tree, offset).orElse(null);
        return edit != null ? SyntaxMapper.textEdit(edit) : null;
    }

    /**
     * @param pattern              step pattern string
     * @param patternKind          {@code "EXPRESSION"} or {@code "REGEX"} (defaults to {@code "EXPRESSION"})
     * @param methodParameterCount number of parameters of the step method, or negative to skip the count check
     * @return highlights and validation issues for {@code pattern}
     */
    @JSExport
    public JSObject analyzeStepExpression(String pattern, @Nullable String patternKind, int methodParameterCount) {
        String source = Objects.requireNonNull(pattern, "pattern");
        StepType.PatternKind kind = "REGEX".equalsIgnoreCase(patternKind)
                ? StepType.PatternKind.REGEX
                : StepType.PatternKind.EXPRESSION;
        return SyntaxMapper.stepExpressionAnalysis(
                StepExpressionAnalysis.highlights(source, kind, language.parameterTypes()),
                StepExpressionAnalysis.validate(source, kind, language.parameterTypes(), methodParameterCount));
    }

    /**
     * @param pattern step pattern string
     * @param offset  0-based UTF-16 offset inside {@code pattern}
     * @return parameter type completion candidates
     */
    @JSExport
    public JSArray<@Nullable JSObject> completeStepExpression(String pattern, int offset) {
        return SyntaxMapper.stepExpressionCompletions(StepExpressionAnalysis.completions(
                Objects.requireNonNull(pattern, "pattern"), offset, language.parameterTypes()));
    }

    /**
     * @param query PickleFlow tag query string
     * @return highlights and syntax/schema validation issues
     */
    @JSExport
    public JSObject analyzeQuery(String query) {
        String source = Objects.requireNonNull(query, "query");
        return SyntaxMapper.queryAnalysis(
                QueryAnalysis.highlights(source),
                QueryAnalysis.validate(source, language.tagTypes()));
    }

    /**
     * @param query  PickleFlow tag query string
     * @param offset 0-based UTF-16 cursor offset
     * @return context-aware query completions
     */
    @JSExport
    public JSArray<@Nullable JSObject> completeQuery(String query, int offset) {
        return SyntaxMapper.queryCompletions(QueryAnalysis.completions(
                Objects.requireNonNull(query, "query"), offset, language.tagTypes()));
    }

    /**
     * @param text  Gherkin text
     * @param query PickleFlow tag query string
     * @return matching scenarios in document order
     */
    @JSExport
    public JSArray<@Nullable JSObject> matchingScenarios(String text, String query) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return SyntaxMapper.runTargets(language.matchingScenarios(tree, Objects.requireNonNull(query, "query")));
    }

    /**
     * @param text       Gherkin text
     * @param oldTagName previous tag name
     * @param newTagName replacement tag name
     * @return replacement edits renaming every matching tag
     */
    @JSExport
    public JSArray<@Nullable JSObject> renameTag(String text, String oldTagName, String newTagName) {
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return ModelMapper.textEdits(TagRenames.renameTag(tree,
                Objects.requireNonNull(oldTagName, "oldTagName"),
                Objects.requireNonNull(newTagName, "newTagName")));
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
        SyntaxTree tree = language.parse(Objects.requireNonNull(text, "text"));
        return ModelMapper.textEdits(TagRenames.renameAttribute(tree,
                Objects.requireNonNull(tagName, "tagName"),
                Objects.requireNonNull(oldAttribute, "oldAttribute"),
                Objects.requireNonNull(newAttribute, "newAttribute")));
    }
}
