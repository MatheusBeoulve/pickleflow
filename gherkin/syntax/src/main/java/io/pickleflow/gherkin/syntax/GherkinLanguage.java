package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What Gherkin text may contain in a project: its dialects, the tag types its tags are checked against, the
 * {@link DocStringLanguage}s DocStrings may be written in, and the syntax of placeholders and expressions. A host builds
 * it from what it knows of the project, a {@link GherkinVocabulary} (found on a class path, read from an IDE's index or
 * loaded as vocabulary data); this class finds nothing itself. Editors and language servers read text with it, broken
 * text included: they need no feature model.
 *
 * <pre>{@code
 * GherkinLanguage language = GherkinLanguage.builder().vocabulary(vocabulary).build();
 * SyntaxTree tree = language.parse(text);
 * List<Diagnostic> problems = language.diagnostics(tree);
 * }</pre>
 *
 * <p>Each analysis of a tree ({@link #diagnostics}, {@link #docStrings}, {@link #values}, {@link #parameters},
 * {@link #highlights}, {@link #quickFixes}) is computed once and kept with the tree: an editor parsing once per change
 * asks again for free. Placeholders and expressions are found according to {@link #valueSyntax()} (use
 * {@link ValueSyntax.Builder#noPlaceholders()} and {@link ValueSyntax.Builder#noExpressions()} to disable). Languages
 * are immutable and thread-safe.</p>
 *
 * @since 0.1.0
 */
public final class GherkinLanguage {

    private static final GherkinLanguage STANDARD = builder().build();

    private final GherkinDialects dialects;
    private final DocStringLanguages docStringLanguages;
    private final List<String> declaredDocStringTypes;
    private final List<String> docStringTypes;
    private final List<TagType> tagTypes;
    private final List<StepType> stepTypes;
    private final List<ParameterTypeSchema> parameterTypes;
    private final StepMatcher stepMatcher;
    private final MetaTagValidator metaTags;
    private final ValueSyntax valueSyntax;
    private final boolean strictTags;
    private final boolean allowFlags;
    private final Diagnostic.Severity strictTagsSeverity;
    private final List<KnownVariable> variables;
    private final GherkinSyntaxParser parser;

    /**
     * The analyses of one tree, each computed on first use, kept with the tree ({@link SyntaxTree#analysis}).
     */
    private static final class Analysis {
        volatile @Nullable List<Diagnostic> diagnostics;
        volatile @Nullable List<DocStringInjection> docStrings;
        volatile @Nullable List<ValueSpan> values;
        volatile @Nullable List<OutlineParameter> parameters;
        volatile @Nullable List<Highlights.Highlight> highlights;
        volatile @Nullable List<QuickFixes.Fix> quickFixes;
        volatile @Nullable List<InlayHints.Hint> inlayHints;
        volatile @Nullable List<ProseRanges.Range> proseRanges;
        volatile @Nullable StepAnalysis steps;
    }

    private GherkinLanguage(Builder builder) {
        this.dialects = builder.dialects;
        this.docStringLanguages = builder.docStringLanguages;
        this.declaredDocStringTypes = List.copyOf(builder.docStringTypes);
        this.docStringTypes = collectDocStringTypes(this.declaredDocStringTypes, this.docStringLanguages);
        this.tagTypes = List.copyOf(builder.tagTypes);
        this.stepTypes = List.copyOf(builder.stepTypes);
        this.parameterTypes = List.copyOf(builder.parameterTypes);
        this.stepMatcher = StepMatcher.of(this.stepTypes, this.parameterTypes, builder.valueSyntax);
        MetaTagValidator validator = MetaTagValidator.of(tagTypes).valueSyntax(builder.valueSyntax);
        this.metaTags = builder.strictTags ? validator.strict(builder.allowFlags, builder.strictTagsSeverity) : validator;
        this.valueSyntax = builder.valueSyntax;
        this.strictTags = builder.strictTags;
        this.allowFlags = builder.allowFlags;
        this.strictTagsSeverity = builder.strictTagsSeverity;
        this.variables = List.copyOf(builder.variables);
        this.parser = new GherkinSyntaxParser(dialects);
    }

    /**
     * @return English only ({@link GherkinDialects#standard()}, the only built-in
     *         dialect), no DocString language, no tag type, and the default value syntax
     */
    public static GherkinLanguage standard() {
        return STANDARD;
    }

    /**
     * @return a builder of the {@linkplain #standard() standard} language
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @return a builder of this language
     */
    public Builder toBuilder() {
        Builder builder = new Builder().dialects(dialects).docStringLanguages(docStringLanguages)
                .docStringTypes(declaredDocStringTypes).tagTypes(tagTypes)
                .stepTypes(stepTypes).replaceParameterTypes(parameterTypes)
                .valueSyntax(valueSyntax);
        variables.forEach(variable -> builder.variable(variable.name(), variable.description()));
        return strictTags ? builder.strictTags(allowFlags, strictTagsSeverity) : builder;
    }

    /**
     * @return the dialects a {@code # language:} header may name
     */
    public GherkinDialects dialects() {
        return dialects;
    }

    /**
     * @return the languages DocStrings may be written in
     */
    public DocStringLanguages docStringLanguages() {
        return docStringLanguages;
    }

    /**
     * @return known DocString content types (declared and from {@link #docStringLanguages()}), in declaration order;
     *         of types differing only in case or surrounding spaces, as {@link DocStringLanguages} matches them, the
     *         first is kept
     */
    public List<String> docStringTypes() {
        return docStringTypes;
    }

    /**
     * @return the tag types tags are checked against
     */
    public List<TagType> tagTypes() {
        return tagTypes;
    }

    /**
     * Returns the step definitions steps are matched against.
     *
     * @return step definition schemas, in declaration order
     */
    public List<StepType> stepTypes() {
        return stepTypes;
    }

    /**
     * Returns every parameter type this language's step expressions may use.
     *
     * @return the parameter types, the {@linkplain ParameterTypeSchema#defaults() defaults} unless set otherwise
     */
    public List<ParameterTypeSchema> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Returns the compiled step matcher for this language's step and parameter definitions.
     *
     * @return compiled step matcher
     */
    public StepMatcher stepMatcher() {
        return stepMatcher;
    }

    /**
     * Returns the step definitions that cannot compile with this language's parameter types, such as one naming a
     * parameter type there is none of, and why. They never match, so steps they were meant for read as unimplemented.
     *
     * @return the invalid step definitions, in declaration order
     */
    public List<StepMatcher.InvalidStep> invalidSteps() {
        return stepMatcher.invalidSteps();
    }

    /**
     * @return how placeholders and expressions are written
     */
    public ValueSyntax valueSyntax() {
        return valueSyntax;
    }

    /**
     * Returns all tag types declaring {@code tag} (ignoring leading {@code @} and case).
     *
     * @param tag a tag name, with or without its {@code @}, in any case, or one of its type's aliases
     * @return all matching tag types, in declaration order
     */
    public List<TagType> tagTypes(String tag) {
        String wanted = Objects.requireNonNull(tag, "tag").startsWith("@") ? tag.substring(1) : tag;
        List<TagType> matches = new ArrayList<>();
        for (TagType type : tagTypes) {
            for (String name : type.names()) {
                if (name.equalsIgnoreCase(wanted)) {
                    matches.add(type);
                    break;
                }
            }
        }
        return List.copyOf(matches);
    }

    /**
     * The unique tag type a tag is written by, so an editor shows its description and attributes.
     *
     * @param tag a tag name, with or without its {@code @}, in any case, or one of its type's aliases
     * @return its type, or empty if no tag type declares it or more than one does
     */
    public Optional<TagType> tagType(String tag) {
        List<TagType> matches = tagTypes(tag);
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    /**
     * @return whether only tags with a tag type are accepted
     */
    public boolean strictTags() {
        return strictTags;
    }

    /**
     * Returns the severity applied to non-provided tag information when {@link #strictTags()} is enabled.
     *
     * @return strict-tag finding severity
     */
    public Diagnostic.Severity strictTagsSeverity() {
        return strictTagsSeverity;
    }

    /**
     * Where a tree keeps its languages' analyses of it. The slot holds the analyses of the {@value #KEPT_ANALYSES} languages
     * that analyzed the tree most recently, so a tree analyzed by a few languages in turn, as an editor's tree is by its
     * glue's language and that of the glue out of its reach, does not analyze itself again on every switch, and a tree
     * that outlives languages, as an editor's tree of a file does while the glue around it changes, does not keep them all.
     */
    private static final Object ANALYSIS_SLOT = new Object();

    /** How many languages' analyses a tree keeps. */
    private static final int KEPT_ANALYSES = 4;

    /** An analysis, with the language it is of. */
    private record OwnedAnalysis(GherkinLanguage language, Analysis analysis) {}

    /** A tree's analysis slot: its latest languages' analyses, most recent first. */
    private static final class AnalysisSlot {
        private volatile List<OwnedAnalysis> recent = List.of();
    }

    @SuppressWarnings("ReferenceEquality") // an analysis is of one language instance
    private Analysis analysis(SyntaxTree tree) {
        AnalysisSlot slot = Objects.requireNonNull(tree, "tree").analysis(ANALYSIS_SLOT, AnalysisSlot::new);
        List<OwnedAnalysis> recent = slot.recent;
        for (OwnedAnalysis owned : recent) {
            if (owned.language() == this) {
                return owned.analysis();
            }
        }
        // two threads may both make one, or drop another's; any analysis is complete, as it fills itself in lazily
        OwnedAnalysis created = new OwnedAnalysis(this, new Analysis());
        List<OwnedAnalysis> next = new ArrayList<>(KEPT_ANALYSES);
        next.add(created);
        next.addAll(recent.subList(0, Math.min(recent.size(), KEPT_ANALYSES - 1)));
        slot.recent = List.copyOf(next);
        return created.analysis();
    }

    /**
     * @param text Gherkin text
     * @return its tree, in this language's dialects
     */
    public SyntaxTree parse(CharSequence text) {
        return parser.parse(text);
    }

    /**
     * Parses {@code text} in this language's dialects directly into {@code sink}, without building a {@link SyntaxTree}.
     *
     * @param text Gherkin text
     * @param sink the sink receiving syntax nodes, tokens, feature headers and syntax diagnostics
     */
    public void parse(CharSequence text, TreeSink sink) {
        parser.parse(text, sink);
    }

    /**
     * Formats {@code tree} with {@link GherkinFormatter.Options#DEFAULT}, keeping the text's line separator, and this
     * language's {@linkplain #docStringLanguages() DocString languages}, broken text included.
     *
     * @param tree a syntax tree
     * @return the formatted text
     */
    public String format(SyntaxTree tree) {
        return GherkinFormatter.format(Objects.requireNonNull(tree, "tree"), docStringLanguages);
    }

    /**
     * Formats {@code tree} with {@code options} and this language's {@linkplain #docStringLanguages() DocString
     * languages}, broken text included.
     *
     * @param tree    a syntax tree
     * @param options formatting options
     * @return the formatted text
     */
    public String format(SyntaxTree tree, GherkinFormatter.Options options) {
        return GherkinFormatter.format(Objects.requireNonNull(tree, "tree"), docStringLanguages, options);
    }

    /**
     * Every problem of a tree: its syntax errors, its tags that their tag types reject (or that have none,
     * with {@linkplain #strictTags() strict tags}), its DocStrings that their languages cannot read
     * ({@link Problem#DOCSTRING_INVALID}), the outline parameters that name no Examples column
     * ({@link Problem#OUTLINE_UNKNOWN_PARAMETER}, a warning: the text stays as written), the steps that match no
     * {@linkplain #stepTypes() step type}, several, one taking another argument, or a deprecated one (when step types
     * are given), and the
     * {@linkplain Problem.Group#LINT lint} warnings: annotation tags without {@code # extended: true}, no feature,
     * missing names, repeated feature names, scenarios without steps, scenario outlines without Examples.
     *
     * @param tree a tree this language parsed
     * @return the problems, in text order
     */
    public List<Diagnostic> diagnostics(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<Diagnostic> cached = analysis.diagnostics;
        if (cached == null) {
            cached = List.copyOf(computeDiagnostics(tree));
            analysis.diagnostics = cached;
        }
        return cached;
    }

    private List<Diagnostic> computeDiagnostics(SyntaxTree tree) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        diagnostics.addAll(tree.errors());
        diagnostics.addAll(metaTags.validate(tree));
        for (DocStringInjection injection : docStrings(tree)) {
            DocStringLanguage language = injection.language();
            if (language != null) {
                for (DocStringProblem problem : language.validate(injection.content())) {
                    diagnostics.add(docStringProblem(injection, problem));
                }
            }
        }
        for (SyntaxNode outline : ScenarioOutlines.all(tree)) {
            if (outline.node(NodeKind.EXAMPLES) == null) {
                continue;
            }
            List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(tree, outline);
            Set<String> names = new HashSet<>();
            columns.forEach(column -> names.add(column.name()));
            for (OutlineParameter parameter : ScenarioOutlines.parameters(tree, outline)) {
                if (!names.contains(parameter.name())) {
                    diagnostics.add(Diagnostic.of(Problem.OUTLINE_UNKNOWN_PARAMETER, parameter.offset(), parameter.end(),
                            "name", parameter.name()));
                }
            }
        }
        diagnostics.addAll(stepAnalysis(tree).diagnostics());
        diagnostics.addAll(Lints.of(tree));
        diagnostics.sort(Comparator.comparingInt(Diagnostic::offset));
        return diagnostics;
    }

    /**
     * @param tree a tree this language parsed
     * @return its DocStrings' contents and languages, in text order
     */
    public List<DocStringInjection> docStrings(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<DocStringInjection> cached = analysis.docStrings;
        if (cached == null) {
            cached = List.copyOf(computeDocStrings(tree));
            analysis.docStrings = cached;
        }
        return cached;
    }

    private List<DocStringInjection> computeDocStrings(SyntaxTree tree) {
        List<DocStringInjection> injections = new ArrayList<>();
        collect(tree, tree.root(), injections);
        return injections;
    }

    /**
     * Where placeholders ({@code ${key}}) and expressions ({@code #{...}}) are: in names, steps, table cells,
     * DocStrings and quoted tag values.
     *
     * @param tree a tree this language parsed
     * @return the spans, their offsets in the tree's text, in text order
     */
    public List<ValueSpan> values(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<ValueSpan> cached = analysis.values;
        if (cached == null) {
            cached = List.copyOf(computeValues(tree));
            analysis.values = cached;
        }
        return cached;
    }

    private List<ValueSpan> computeValues(SyntaxTree tree) {
        ValueSyntax syntax = this.valueSyntax;
        ValueSyntax.Delimiters placeholder = syntax.placeholder();
        ValueSyntax.Delimiters expression = syntax.expression();
        if (placeholder == null && expression == null) {
            return List.of();
        }
        String pOpen = placeholder != null ? placeholder.open() : null;
        char pFirst = pOpen != null ? pOpen.charAt(0) : 0;
        String eOpen = expression != null ? expression.open() : null;
        char eFirst = eOpen != null ? eOpen.charAt(0) : 0;
        List<ValueSpan> spans = new ArrayList<>();
        collectTokenValues(tree.root(), tree.text(), syntax, pOpen, pFirst, eOpen, eFirst, spans);
        for (DocStringInjection injection : docStrings(tree)) {
            String content = injection.content();
            if (mayContainValue(content, 0, content.length(), pOpen, pFirst, eOpen, eFirst)) {
                for (ValueSpan span : syntax.find(content)) {
                    spans.add(new ValueSpan(span.kind(), injection.documentOffset(span.start()),
                            injection.documentOffset(span.end()), span.body(), span.closed()));
                }
            }
        }
        if (spans.size() > 1) {
            spans.sort(Comparator.comparingInt(ValueSpan::start));
        }
        return spans;
    }

    private static void collectTokenValues(SyntaxNode node, String source, ValueSyntax syntax,
                                           @Nullable String pOpen, char pFirst,
                                           @Nullable String eOpen, char eFirst, List<ValueSpan> spans) {
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token -> {
                    switch (token.kind()) {
                        case NAME, STEP_TEXT, CELL -> {
                            int start = token.offset();
                            int end = token.end();
                            if (mayContainValue(source, start, end, pOpen, pFirst, eOpen, eFirst)) {
                                shift(syntax.find(token.text()), start, spans);
                            }
                        }
                        case STRING -> {
                            int start = token.offset() + 1;
                            boolean closed = token.length() > 1
                                    && token.charAt(token.length() - 1) == token.charAt(0);
                            int end = closed ? token.end() - 1 : token.end();
                            if (start < end && mayContainValue(source, start, end, pOpen, pFirst, eOpen, eFirst)) {
                                shift(syntax.find(source.substring(start, end)), start, spans);
                            }
                        }
                        default -> {
                            // no values elsewhere
                        }
                    }
                }
                case SyntaxNode inner -> {
                    if (inner.kind() != NodeKind.DOC_STRING && inner.kind() != NodeKind.DESCRIPTION) {
                        collectTokenValues(inner, source, syntax, pOpen, pFirst, eOpen, eFirst, spans);
                    }
                }
            }
        }
    }

    private static boolean mayContainValue(String source, int start, int end,
                                           @Nullable String pOpen, char pFirst,
                                           @Nullable String eOpen, char eFirst) {
        return (pOpen != null && containsOpen(source, start, end, pOpen, pFirst))
                || (eOpen != null && containsOpen(source, start, end, eOpen, eFirst));
    }

    private static boolean containsOpen(String source, int start, int end, String open, char first) {
        int len = open.length();
        for (int i = start; i + len <= end; i++) {
            if (source.charAt(i) == first && source.regionMatches(i, open, 0, len)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The {@code <column>} parameters of the Scenario Outlines ({@link ScenarioOutlines}): in their names, step text,
     * table cells and DocStrings.
     *
     * @param tree a tree this language parsed
     * @return the parameters, at offsets in the tree's text, in text order
     */
    public List<OutlineParameter> parameters(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<OutlineParameter> cached = analysis.parameters;
        if (cached == null) {
            cached = List.copyOf(computeParameters(tree));
            analysis.parameters = cached;
        }
        return cached;
    }

    private List<OutlineParameter> computeParameters(SyntaxTree tree) {
        List<OutlineParameter> parameters = new ArrayList<>();
        ScenarioOutlines.all(tree).forEach(outline -> parameters.addAll(ScenarioOutlines.parameters(tree, outline)));
        parameters.sort(Comparator.comparingInt(OutlineParameter::offset));
        return parameters;
    }

    /**
     * What to color where ({@link Highlights}): the tokens, with placeholders, expressions and outline parameters
     * colored on top.
     *
     * @param tree a tree this language parsed
     * @return the runs, in text order
     */
    public List<Highlights.Highlight> highlights(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<Highlights.Highlight> cached = analysis.highlights;
        if (cached == null) {
            cached = List.copyOf(computeHighlights(tree));
            analysis.highlights = cached;
        }
        return cached;
    }

    private List<Highlights.Highlight> computeHighlights(SyntaxTree tree) {
        return Highlights.of(tree, values(tree), parameters(tree), stepAnalysis(tree).arguments());
    }

    Optional<StepMatcher.Match> matchStep(SyntaxTree tree, SyntaxNode stepNode) {
        return Optional.ofNullable(stepAnalysis(tree).matchesByStep().get(stepNode));
    }

    /**
     * Returns the step definition matching the step at {@code offset}, if any.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return the unique match for the step at {@code offset}, or empty when none matches or {@code offset} is not on
     *         a step
     */
    public Optional<StepMatcher.Match> matchedStepAt(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        SyntaxNode stepNode = stepNodeAt(tree, offset);
        if (stepNode == null && offset > 0) {
            SyntaxNode previous = stepNodeAt(tree, offset - 1);
            if (previous != null && offset <= previous.end()) {
                stepNode = previous;
            }
        }
        return stepNode != null ? matchStep(tree, stepNode) : Optional.empty();
    }

    private static @Nullable SyntaxNode stepNodeAt(SyntaxTree tree, int offset) {
        List<SyntaxNode> nodes = tree.nodesAt(offset);
        for (int i = nodes.size() - 1; i >= 0; i--) {
            SyntaxNode node = nodes.get(i);
            if (node.kind() == NodeKind.STEP) {
                return node;
            }
        }
        return null;
    }

    StepAnalysis stepAnalysis(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        StepAnalysis cached = analysis.steps;
        if (cached == null) {
            cached = StepAnalysis.of(stepMatcher, tree);
            analysis.steps = cached;
        }
        return cached;
    }

    /**
     * Explains the scenario at {@code offset}: its tags, the steps it runs with the definition that runs each where
     * it runs, its Examples and its problems.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 offset in {@code tree.text()}, anywhere in the scenario, its tags included
     * @return the explanation, or empty when {@code offset} is in no scenario of a feature
     */
    public Optional<ScenarioExplanation> explainScenario(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        return ScenarioExplanation.at(this, tree, offset);
    }

    /**
     * Returns portable editor inlay hints (step argument parameter names and inherited tags) for {@code tree}.
     *
     * @param tree a tree this language parsed
     * @return inlay hints in document order
     */
    public List<InlayHints.Hint> inlayHints(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<InlayHints.Hint> cached = analysis.inlayHints;
        if (cached == null) {
            cached = InlayHints.of(this, tree);
            analysis.inlayHints = cached;
        }
        return cached;
    }

    /**
     * Returns spellcheckable natural-language prose ranges in {@code tree}.
     *
     * @param tree a tree this language parsed
     * @return prose ranges in document order
     */
    public List<ProseRanges.Range> proseRanges(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<ProseRanges.Range> cached = analysis.proseRanges;
        if (cached == null) {
            cached = ProseRanges.of(tree, valueSyntax);
            analysis.proseRanges = cached;
        }
        return cached;
    }

    /**
     * Infers a language-neutral step skeleton for the step at {@code offset}, if any.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return inferred skeleton, or empty when {@code offset} is not inside a step
     */
    public Optional<StepSnippets.Skeleton> stepSnippetAt(SyntaxTree tree, int offset) {
        return StepSnippets.forStepAt(Objects.requireNonNull(tree, "tree"), offset);
    }

    /**
     * Resolves Scenario Outline header declarations and {@code <placeholder>} usages at {@code offset}.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return outline column references, or empty when none is at {@code offset}
     */
    public Optional<ScenarioOutlines.PlaceholderReferences> outlineReferencesAt(SyntaxTree tree, int offset) {
        return ScenarioOutlines.referencesAt(Objects.requireNonNull(tree, "tree"), offset);
    }

    /**
     * Evaluates a PickleFlow tag query against scenarios in {@code tree}, matching a tag type's aliases like its
     * canonical name.
     *
     * @param tree  a tree this language parsed
     * @param query query text (blank matches all scenarios)
     * @return matching scenario targets in document order
     */
    public List<DocumentOutline.RunTarget> matchingScenarios(SyntaxTree tree, String query) {
        return QueryAnalysis.matchingScenarios(Objects.requireNonNull(tree, "tree"),
                Objects.requireNonNull(query, "query"), tagTypes);
    }

    /**
     * Completion items at {@code offset} in {@code tree}.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 cursor offset in {@code tree.text()}
     * @return completion items, in display order; none for an offset outside the text
     */
    public List<Completions.Item> complete(SyntaxTree tree, int offset) {
        return Completions.at(this, Objects.requireNonNull(tree, "tree"), offset);
    }

    /**
     * Hover documentation at {@code offset} in {@code tree}.
     *
     * @param tree   a tree this language parsed
     * @param offset 0-based UTF-16 cursor offset in {@code tree.text()}
     * @return hover information, or empty when nothing at {@code offset} has hover documentation or it is outside the
     *         text
     */
    public Optional<Hovers.Hover> hover(SyntaxTree tree, int offset) {
        return Hovers.at(this, Objects.requireNonNull(tree, "tree"), offset);
    }

    /**
     * Quick fixes across {@code tree}'s diagnostics, in diagnostic order.
     *
     * @param tree a tree this language parsed
     * @return quick fixes for diagnostics in {@code tree}
     */
    public List<QuickFixes.Fix> quickFixes(SyntaxTree tree) {
        Analysis analysis = analysis(tree);
        List<QuickFixes.Fix> cached = analysis.quickFixes;
        if (cached == null) {
            cached = List.copyOf(QuickFixes.of(this, tree));
            analysis.quickFixes = cached;
        }
        return cached;
    }

    /**
     * Quick fixes for a single {@link Diagnostic} of {@code tree}.
     *
     * @param tree       a tree this language parsed
     * @param diagnostic the target diagnostic
     * @return quick fixes for {@code diagnostic}
     */
    public List<QuickFixes.Fix> quickFixes(SyntaxTree tree, Diagnostic diagnostic) {
        return QuickFixes.forDiagnostic(this, Objects.requireNonNull(tree, "tree"),
                Objects.requireNonNull(diagnostic, "diagnostic"));
    }

    private static List<String> collectDocStringTypes(List<String> declared, DocStringLanguages languages) {
        Set<String> seen = new HashSet<>();
        List<String> merged = new ArrayList<>();
        for (String type : declared) {
            addDocStringType(type, seen, merged);
        }
        for (DocStringLanguage lang : languages.languages()) {
            for (String type : lang.contentTypes()) {
                addDocStringType(type, seen, merged);
            }
        }
        return List.copyOf(merged);
    }

    /** Adds {@code type} unless one equal to it ignoring case and surrounding spaces, as languages match, was. */
    private static void addDocStringType(String type, Set<String> seen, List<String> merged) {
        if (seen.add(type.strip().toLowerCase(Locale.ROOT))) {
            merged.add(type);
        }
    }

    /**
     * The variables placeholders and expressions may name, for completion: the scenario's ({@code scenario},
     * {@code scenario.name}, {@code feature}, {@code feature.name}, {@code rule}, {@code rule.name}, {@code status}),
     * then those the builder was given, such as a configuration's keys.
     *
     * @return the variables, built-in ones first
     */
    public List<KnownVariable> variables() {
        List<KnownVariable> all = new ArrayList<>(BUILT_IN_VARIABLES);
        all.addAll(variables);
        return all;
    }

    /**
     * A variable a placeholder ({@code ${name}}) or expression ({@code #{#name}}) may name.
     *
     * @param name        its name, such as {@code scenario.name} or {@code gateway.url}
     * @param description what it holds
     * @param builtIn     whether every scenario has it
     */
    public record KnownVariable(String name, String description, boolean builtIn) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public KnownVariable {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    private static final List<KnownVariable> BUILT_IN_VARIABLES = List.of(
            new KnownVariable("scenario", "The running scenario", true),
            new KnownVariable("scenario.name", "The running scenario's name", true),
            new KnownVariable("feature", "The running scenario's feature", true),
            new KnownVariable("feature.name", "The feature's name", true),
            new KnownVariable("rule", "The running scenario's rule, when inside one", true),
            new KnownVariable("rule.name", "The rule's name", true),
            new KnownVariable("status", "The scenario's status, once known", true));

    private void collect(SyntaxTree tree, SyntaxNode node, List<DocStringInjection> injections) {
        if (node.kind() == NodeKind.DOC_STRING) {
            injections.add(DocStringInjection.of(tree, node, docStringLanguages));
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                switch (inner.kind()) {
                    case FILE, FEATURE, RULE, BACKGROUND, SCENARIO, STEP, DOC_STRING, ERROR ->
                            collect(tree, inner, injections);
                    default -> {
                        // no DocStrings inside tags, descriptions, examples or data tables
                    }
                }
            }
        }
    }

    /** A problem on line {@code n} of the content, at that line; at the opening fence when its line is unknown. */
    private static Diagnostic docStringProblem(DocStringInjection injection, DocStringProblem problem) {
        String content = injection.content();
        int start = -1;
        if (problem.line() > 0) {
            start = 0;
            for (int line = 1; line < problem.line() && start >= 0; line++) {
                int newline = content.indexOf('\n', start);
                start = newline < 0 ? -1 : newline + 1;
            }
        }
        String type = Objects.requireNonNullElse(injection.contentType(), "");
        if (start < 0) {
            SyntaxToken fence = injection.node().token(TokenKind.DOCSTRING_FENCE);
            if (fence == null) {
                throw new IllegalStateException(injection.node() + " has no opening fence");
            }
            return Diagnostic.of(Problem.DOCSTRING_INVALID, fence.offset(), fence.end(), "contentType", type,
                    "reason", problem.message());
        }
        int lineEnd = content.indexOf('\n', start);
        int end = lineEnd < 0 ? content.length() : lineEnd;
        int offset = injection.documentOffset(start);
        return Diagnostic.of(Problem.DOCSTRING_INVALID, offset, Math.max(injection.documentOffset(end), offset + 1),
                "contentType", type, "reason", problem.message());
    }

    private static void shift(List<ValueSpan> found, int offset, List<ValueSpan> spans) {
        for (ValueSpan span : found) {
            spans.add(new ValueSpan(span.kind(), span.start() + offset, span.end() + offset, span.body(), span.closed()));
        }
    }

    /**
     * Builds a {@link GherkinLanguage}; every part defaults to the {@linkplain #standard() standard} language's.
     */
    public static final class Builder {

        private GherkinDialects dialects = GherkinDialects.standard();
        private DocStringLanguages docStringLanguages = DocStringLanguages.none();
        private List<String> docStringTypes = List.of();
        private List<TagType> tagTypes = List.of();
        private List<StepType> stepTypes = List.of();
        private List<ParameterTypeSchema> parameterTypes = ParameterTypeSchema.defaults();
        private ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        private boolean strictTags;
        private boolean allowFlags;
        private Diagnostic.Severity strictTagsSeverity = Diagnostic.Severity.ERROR;
        private final List<KnownVariable> variables = new ArrayList<>();

        private Builder() {}

        /**
         * Adds a variable placeholders and expressions may name, besides the scenario's, such as a key of the
         * project's configuration.
         *
         * @param name        its name
         * @param description what it holds
         * @return this builder
         */
        public Builder variable(String name, String description) {
            variables.add(new KnownVariable(name, description, false));
            return this;
        }

        /**
         * @param dialects the dialects a {@code # language:} header may name
         * @return this builder
         */
        public Builder dialects(GherkinDialects dialects) {
            this.dialects = Objects.requireNonNull(dialects, "dialects");
            return this;
        }

        /**
         * @param docStringLanguages the languages DocStrings may be written in
         * @return this builder
         */
        public Builder docStringLanguages(DocStringLanguages docStringLanguages) {
            this.docStringLanguages = Objects.requireNonNull(docStringLanguages, "docStringLanguages");
            return this;
        }

        /**
         * @param docStringTypes known DocString content types for editor completion
         * @return this builder
         */
        public Builder docStringTypes(Collection<String> docStringTypes) {
            this.docStringTypes = List.copyOf(docStringTypes);
            return this;
        }

        /**
         * @param tagTypes the tag types tags are checked against
         * @return this builder
         */
        public Builder tagTypes(Collection<TagType> tagTypes) {
            this.tagTypes = List.copyOf(tagTypes);
            return this;
        }

        /**
         * Sets the step definitions steps are matched, completed, and hovered against.
         *
         * @param stepTypes the step definitions
         * @return this builder
         */
        public Builder stepTypes(Collection<StepType> stepTypes) {
            this.stepTypes = List.copyOf(Objects.requireNonNull(stepTypes, "stepTypes"));
            return this;
        }

        /**
         * Sets every parameter type the step expressions of {@code stepTypes} may use, replacing the ones before, the
         * {@linkplain ParameterTypeSchema#defaults() defaults} included.
         *
         * @param parameterTypes the parameter types
         * @return this builder
         */
        public Builder replaceParameterTypes(Collection<ParameterTypeSchema> parameterTypes) {
            this.parameterTypes = List.copyOf(Objects.requireNonNull(parameterTypes, "parameterTypes"));
            return this;
        }

        /**
         * Adds a parameter type step expressions may use, in place of the one with the same placeholder if there is one.
         *
         * @param parameterType a further parameter type
         * @return this builder
         */
        public Builder parameterType(ParameterTypeSchema parameterType) {
            Objects.requireNonNull(parameterType, "parameterType");
            List<ParameterTypeSchema> types = new ArrayList<>(parameterTypes);
            types.removeIf(type -> type.placeholder().equals(parameterType.placeholder()));
            types.add(parameterType);
            this.parameterTypes = List.copyOf(types);
            return this;
        }

        /**
         * Takes a vocabulary's dialects, tag types, step definitions, parameter types, DocString types, value syntax
         * and variables, replacing those set before; DocString languages are code, given with
         * {@link #docStringLanguages(DocStringLanguages)}.
         *
         * @param vocabulary what the host knows of the project
         * @return this builder
         */
        public Builder vocabulary(GherkinVocabulary vocabulary) {
            Objects.requireNonNull(vocabulary, "vocabulary");
            dialects(vocabulary.dialects()).tagTypes(vocabulary.tagTypes())
                    .stepTypes(vocabulary.stepTypes()).replaceParameterTypes(vocabulary.parameterTypes())
                    .docStringTypes(vocabulary.docStringTypes()).valueSyntax(vocabulary.valueSyntax());
            variables.clear();
            vocabulary.variables().forEach(variable -> variable(variable.name(), variable.description()));
            return this;
        }

        /**
         * @param valueSyntax how placeholders and expressions are written
         * @return this builder
         */
        public Builder valueSyntax(ValueSyntax valueSyntax) {
            this.valueSyntax = Objects.requireNonNull(valueSyntax, "valueSyntax");
            return this;
        }

        /**
         * Accepts only tags that have a tag type: the others are {@code META_TAG_UNKNOWN} errors.
         *
         * @param allowFlags whether plain flag tags without attributes (such as {@code @smoke}) are still accepted
         * @return this builder
         */
        public Builder strictTags(boolean allowFlags) {
            return strictTags(allowFlags, Diagnostic.Severity.ERROR);
        }

        /**
         * Enables strict tag checking with configurable severity for non-provided tag information (unknown tags and
         * unknown attributes).
         *
         * @param severity severity assigned to non-provided tag information
         * @return this builder
         */
        public Builder strictTags(Diagnostic.Severity severity) {
            return strictTags(false, severity);
        }

        /**
         * Enables strict tag checking with configurable flag allowance and severity for non-provided tag information.
         *
         * @param allowFlags whether plain flag tags without attributes (such as {@code @smoke}) are still accepted
         * @param severity   severity assigned to non-provided tag information
         * @return this builder
         */
        public Builder strictTags(boolean allowFlags, Diagnostic.Severity severity) {
            this.strictTags = true;
            this.allowFlags = allowFlags;
            this.strictTagsSeverity = Objects.requireNonNull(severity, "severity");
            return this;
        }

        /**
         * @return the language
         */
        public GherkinLanguage build() {
            return new GherkinLanguage(this);
        }
    }
}
