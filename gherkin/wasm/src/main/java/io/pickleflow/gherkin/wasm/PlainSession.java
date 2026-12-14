package io.pickleflow.gherkin.wasm;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.edit.GherkinDocument;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Indentation;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TagRenames;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a {@link GherkinSession} does, in {@link Plain} values: a session bound to one {@link GherkinVocabulary},
 * stateless and immutable, so any number of open files may call it in any order. {@link GherkinSession} only converts
 * its arguments and results to and from JavaScript.
 */
final class PlainSession {

    private final GherkinVocabulary vocabulary;
    private final List<VocabularyProblem> vocabularyProblems;
    private final GherkinLanguage language;
    private final Gherkin gherkin;

    /**
     * @param reading            the vocabulary read, and any problems found reading it
     * @param strictTags         whether a tag the vocabulary does not know is reported
     * @param allowFlags         whether a tag without attributes is allowed anyway under {@code strictTags}
     * @param strictTagsSeverity {@code "WARNING"}, or anything else for errors
     */
    PlainSession(Vocabularies.Reading reading, boolean strictTags, boolean allowFlags,
                 @Nullable String strictTagsSeverity) {
        this.vocabulary = reading.vocabulary();
        this.vocabularyProblems = reading.problems();
        GherkinLanguage.Builder builder = GherkinLanguage.builder().vocabulary(vocabulary);
        if (strictTags) {
            builder.strictTags(allowFlags, "WARNING".equalsIgnoreCase(strictTagsSeverity)
                    ? Diagnostic.Severity.WARNING
                    : Diagnostic.Severity.ERROR);
        }
        this.language = builder.build();
        this.gherkin = DefaultGherkin.builder().vocabulary(vocabulary).build();
    }

    /**
     * @param vocabularyData vocabulary data as {@code JSON.parse} gives it, or {@code null} for the standard one
     * @return what reading it found
     */
    static Vocabularies.Reading readVocabulary(@Nullable Object vocabularyData) {
        return vocabularyData == null
                ? new Vocabularies.Reading(GherkinVocabulary.standard(), List.of())
                : Vocabularies.read(vocabularyData);
    }

    /**
     * @param vocabularyData vocabulary data as {@code JSON.parse} gives it
     * @return {@code { vocabulary, problems }}: the vocabulary normalized, and what was wrong with the data
     */
    static Map<String, @Nullable Object> checkVocabulary(@Nullable Object vocabularyData) {
        Vocabularies.Reading reading = Vocabularies.read(vocabularyData);
        Map<String, @Nullable Object> out = Plain.object();
        out.put("vocabulary", Vocabularies.write(reading.vocabulary()));
        out.put("problems", SyntaxMapper.vocabularyProblems(reading.problems()));
        return out;
    }

    /** @return the standard vocabulary, written as vocabulary data */
    static Object standardVocabulary() {
        return Vocabularies.write(GherkinVocabulary.standard());
    }

    List<@Nullable Object> vocabularyProblems() {
        return SyntaxMapper.vocabularyProblems(vocabularyProblems);
    }

    Object vocabulary() {
        return Vocabularies.write(vocabulary);
    }

    @Nullable Object tagType(String name) {
        TagType found = vocabulary.tagType(Objects.requireNonNull(name, "name")).orElse(null);
        if (found == null) {
            return null;
        }
        Object written = Vocabularies.write(GherkinVocabulary.builder().tagTypes(List.of(found)).build())
                .get("tagTypes");
        return written instanceof List<?> tagTypes && !tagTypes.isEmpty() ? tagTypes.get(0) : null;
    }

    Map<String, @Nullable Object> analyze(String text) {
        SyntaxTree tree = parse(text);
        Map<String, @Nullable Object> out = Plain.object();
        out.put("diagnostics", SyntaxMapper.diagnostics(tree, language.diagnostics(tree)));
        out.put("highlights", SyntaxMapper.highlights(language.highlights(tree)));
        out.put("outline", SyntaxMapper.outline(tree));
        out.put("docStrings", SyntaxMapper.docStrings(language.docStrings(tree)));
        out.put("values", SyntaxMapper.values(language.values(tree), vocabulary.valueSyntax()));
        out.put("parameters", SyntaxMapper.parameters(language.parameters(tree)));
        return out;
    }

    List<@Nullable Object> diagnostics(String text) {
        SyntaxTree tree = parse(text);
        return SyntaxMapper.diagnostics(tree, language.diagnostics(tree));
    }

    List<@Nullable Object> highlights(String text) {
        return SyntaxMapper.highlights(language.highlights(parse(text)));
    }

    Map<String, @Nullable Object> outline(String text) {
        return SyntaxMapper.outline(parse(text));
    }

    List<@Nullable Object> docStrings(String text) {
        return SyntaxMapper.docStrings(language.docStrings(parse(text)));
    }

    List<@Nullable Object> values(String text) {
        return SyntaxMapper.values(language.values(parse(text)), vocabulary.valueSyntax());
    }

    List<@Nullable Object> parameters(String text) {
        return SyntaxMapper.parameters(language.parameters(parse(text)));
    }

    int indentOf(String text, int line) {
        return Indentation.of(parse(text), line);
    }

    int indentAfter(String text, int line) {
        return Indentation.after(parse(text), line);
    }

    @Nullable Map<String, @Nullable Object> tagContext(String text, int offset) {
        return TagContext.at(parse(text), offset).map(SyntaxMapper::tagContext).orElse(null);
    }

    @Nullable Map<String, @Nullable Object> outlineContext(String text, int offset) {
        SyntaxTree tree = parse(text);
        return ScenarioOutlines.at(tree, offset).map(outline -> SyntaxMapper.outlineContext(tree, outline))
                .orElse(null);
    }

    List<@Nullable Object> complete(String text, int offset) {
        return SyntaxMapper.completions(language.complete(parse(text), offset));
    }

    @Nullable Map<String, @Nullable Object> hover(String text, int offset) {
        SyntaxTree tree = parse(text);
        return language.hover(tree, offset).map(hover -> SyntaxMapper.hover(tree, hover)).orElse(null);
    }

    List<@Nullable Object> quickFixes(String text) {
        SyntaxTree tree = parse(text);
        return SyntaxMapper.quickFixes(tree, language.quickFixes(tree));
    }

    String format(String text, @Nullable Object options) {
        SyntaxTree tree = parse(text);
        return language.format(tree, ModelMapper.parseFormatOptions(options, text));
    }

    List<@Nullable Object> parseFeatures(String text) {
        return ModelMapper.features(gherkin.parse(Objects.requireNonNull(text, "text"), null));
    }

    /**
     * @param text      valid Gherkin text
     * @param variables an object of variable values to resolve placeholders and expressions with, or anything else to
     *                  leave them as they are
     * @return the features, Scenario Outlines expanded
     */
    List<@Nullable Object> expand(String text, @Nullable Object variables) {
        List<Feature> expanded = gherkin.parse(Objects.requireNonNull(text, "text"), null).stream()
                .map(gherkin::expand)
                .toList();
        if (variables instanceof Map<?, ?> map) {
            Map<String, @Nullable Object> values = new LinkedHashMap<>();
            map.forEach((key, value) -> values.put(String.valueOf(key), value));
            ExpressionContext context = new VariablesContext(values);
            var interpolator = gherkin.interpolator();
            expanded = expanded.stream().map(feature -> interpolator.resolve(feature, context)).toList();
        }
        return ModelMapper.features(expanded);
    }

    List<@Nullable Object> query(String text, String expression) {
        List<Feature> features = gherkin.parse(Objects.requireNonNull(text, "text"), null);
        return ModelMapper.scenarios(gherkin.scenarios(features, Objects.requireNonNull(expression, "expression")));
    }

    String applyEdits(String text, @Nullable Object edits) {
        return ModelMapper.applyTextEdits(Objects.requireNonNull(text, "text"), edits);
    }

    GherkinDocument document(String text) {
        return GherkinDocument.parse(Objects.requireNonNull(text, "text"), gherkin);
    }

    List<@Nullable Object> inlayHints(String text) {
        SyntaxTree tree = parse(text);
        return SyntaxMapper.inlayHints(tree, language.inlayHints(tree));
    }

    List<@Nullable Object> proseRanges(String text) {
        SyntaxTree tree = parse(text);
        return SyntaxMapper.proseRanges(tree, language.proseRanges(tree));
    }

    @Nullable Map<String, @Nullable Object> outlineReferences(String text, int offset) {
        SyntaxTree tree = parse(text);
        return language.outlineReferencesAt(tree, offset)
                .map(references -> SyntaxMapper.placeholderReferences(tree, references))
                .orElse(null);
    }

    List<@Nullable Object> renameOutlineColumn(String text, int offset, String newName) {
        Objects.requireNonNull(newName, "newName");
        return language.outlineReferencesAt(parse(text), offset)
                .map(references -> SyntaxMapper.textEdits(references.renameEdits(newName)))
                .orElse(List.of());
    }

    @Nullable Map<String, @Nullable Object> stepSnippet(String text, int offset) {
        return language.stepSnippetAt(parse(text), offset).map(SyntaxMapper::stepSkeleton).orElse(null);
    }

    @Nullable Map<String, @Nullable Object> formatTableAt(String text, int offset) {
        return edit(TableEdits.formatTableAt(parse(text), offset).orElse(null));
    }

    @Nullable Map<String, @Nullable Object> nextTableCell(String text, int offset) {
        SyntaxTree tree = parse(text);
        return TableEdits.nextCell(tree, offset).map(cell -> SyntaxMapper.cellPosition(tree, cell)).orElse(null);
    }

    @Nullable Map<String, @Nullable Object> previousTableCell(String text, int offset) {
        SyntaxTree tree = parse(text);
        return TableEdits.previousCell(tree, offset).map(cell -> SyntaxMapper.cellPosition(tree, cell))
                .orElse(null);
    }

    @Nullable Map<String, @Nullable Object> insertTableRow(String text, int offset) {
        return edit(TableEdits.insertRowAfter(parse(text), offset).orElse(null));
    }

    @Nullable Map<String, @Nullable Object> insertTableColumn(String text, int offset, String header) {
        return edit(TableEdits.insertColumnAfter(parse(text), offset, Objects.requireNonNull(header, "header")).orElse(null));
    }

    @Nullable Map<String, @Nullable Object> convertToOutline(String text, int offset) {
        return edit(TableEdits.convertToOutline(parse(text), offset).orElse(null));
    }

    /**
     * @param pattern              a step pattern
     * @param patternKind          {@code "REGEX"}, or anything else for a step expression
     * @param methodParameterCount how many parameters the step method has, or a negative number not to count them
     * @return {@code { highlights, issues }}
     */
    Map<String, @Nullable Object> analyzeStepExpression(String pattern, @Nullable String patternKind,
                                                        int methodParameterCount) {
        Objects.requireNonNull(pattern, "pattern");
        StepType.PatternKind kind = "REGEX".equalsIgnoreCase(patternKind)
                ? StepType.PatternKind.REGEX
                : StepType.PatternKind.EXPRESSION;
        return SyntaxMapper.stepExpressionAnalysis(
                StepExpressionAnalysis.highlights(pattern, kind, language.parameterTypes()),
                StepExpressionAnalysis.validate(pattern, kind, language.parameterTypes(), methodParameterCount));
    }

    List<@Nullable Object> completeStepExpression(String pattern, int offset) {
        return SyntaxMapper.stepExpressionCompletions(StepExpressionAnalysis.completions(
                Objects.requireNonNull(pattern, "pattern"), offset, language.parameterTypes()));
    }

    Map<String, @Nullable Object> analyzeQuery(String query) {
        Objects.requireNonNull(query, "query");
        return SyntaxMapper.queryAnalysis(QueryAnalysis.highlights(query),
                QueryAnalysis.validate(query, language.tagTypes()));
    }

    List<@Nullable Object> completeQuery(String query, int offset) {
        return SyntaxMapper.queryCompletions(QueryAnalysis.completions(
                Objects.requireNonNull(query, "query"), offset, language.tagTypes()));
    }

    List<@Nullable Object> matchingScenarios(String text, String query) {
        return SyntaxMapper.runTargets(language.matchingScenarios(parse(text),
                Objects.requireNonNull(query, "query")));
    }

    List<@Nullable Object> renameTag(String text, String oldTagName, String newTagName) {
        return SyntaxMapper.textEdits(TagRenames.renameTag(parse(text),
                Objects.requireNonNull(oldTagName, "oldTagName"),
                Objects.requireNonNull(newTagName, "newTagName")));
    }

    List<@Nullable Object> renameTagAttribute(String text, String tagName, String oldAttribute, String newAttribute) {
        return SyntaxMapper.textEdits(TagRenames.renameAttribute(parse(text),
                Objects.requireNonNull(tagName, "tagName"),
                Objects.requireNonNull(oldAttribute, "oldAttribute"),
                Objects.requireNonNull(newAttribute, "newAttribute")));
    }

    private SyntaxTree parse(String text) {
        return language.parse(Objects.requireNonNull(text, "text"));
    }

    private static @Nullable Map<String, @Nullable Object> edit(@Nullable TextEdit edit) {
        return edit != null ? SyntaxMapper.textEdit(edit) : null;
    }

    /** The variables {@link #expand} resolves with; no beans, and expressions restricted. */
    private record VariablesContext(Map<String, @Nullable Object> values) implements ExpressionContext {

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
    }
}
