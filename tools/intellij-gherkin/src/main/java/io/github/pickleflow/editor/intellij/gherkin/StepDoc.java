package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableStep;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.OutlineParameter;
import io.github.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.Nls;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static io.github.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.github.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.grayed;
import static io.github.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.link;
import static io.github.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.row;
import static io.github.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A step: written as in the editor, documented by the definition it matches, with a link to that definition, to the
 * parameter type of each value, and to what converts its table or DocString. A step only a definition out of the
 * feature's reach matches is documented by that definition too, saying why the feature cannot use it; a step nothing
 * matches says so, so that every step has documentation a link can lead to.
 */
final class StepDoc implements FeatureDocSubject {

    private final SyntaxNode step;
    private final @Nullable StepType definition;
    private final StepMatcher.@Nullable Match match;
    private final @Nullable GherkinGlueUnavailability unavailability;
    private final TextRange range;
    private final String title;

    private StepDoc(SyntaxNode step, @Nullable StepType definition, StepMatcher.@Nullable Match match,
                    @Nullable GherkinGlueUnavailability unavailability, TextRange range, String source) {
        this.step = step;
        this.definition = definition;
        this.match = match;
        this.unavailability = unavailability;
        this.range = range;
        this.title = source.substring(range.getStartOffset(), range.getEndOffset()).strip();
    }

    /** @return the step at {@code offset} and the definition it matches, if any; {@code null} when there is no step */
    static @Nullable StepDoc at(FeatureDocContext context, int offset) {
        SyntaxNode step = null;
        for (SyntaxNode node : context.tree().nodesAt(offset)) {
            if (node.kind() == NodeKind.STEP) {
                step = node;
            }
        }
        if (step == null) {
            return null;
        }
        TextRange range = headerRange(step);
        if (offset < range.getStartOffset() || offset > range.getEndOffset()) {
            return null;
        }
        String source = context.tree().text();
        Optional<StepMatcher.Match> match = context.language().matchedStepAt(context.tree(), step.offset());
        if (match.isPresent()) {
            return new StepDoc(step, match.get().stepType(), match.get(), null, range, source);
        }
        SyntaxNode found = step;
        return context.analysis().unavailable().stepAt(context.tree(), step.offset())
                .map(unavailable -> new StepDoc(found, unavailable.step(), null, unavailable.unavailability(),
                        range, source))
                .orElseGet(() -> new StepDoc(found, null, null, null, range, source));
    }

    private static TextRange headerRange(SyntaxNode step) {
        SyntaxToken keyword = step.keyword();
        SyntaxToken text = step.token(TokenKind.STEP_TEXT);
        int start = keyword != null ? keyword.offset() : step.offset();
        int end = text != null ? text.end() : (keyword != null ? keyword.end() : step.end());
        return new TextRange(start, end);
    }

    @Override
    public TextRange range() {
        return range;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public Icon icon() {
        return AllIcons.Nodes.Function;
    }

    /** The definition the step matches, reachable or not; none for a step nothing matches. */
    @Override
    public @Nullable Navigatable source(FeatureDocContext context) {
        return definition == null ? null
                : FeatureDocContext.sourceOf(context.analysis().glue().stepResolver().apply(definition.id()));
    }

    @Override
    public @Nls String hint(FeatureDocContext context) {
        return title + " — " + context.locationText(range.getStartOffset(), null);
    }

    @Override
    public @Nls String html(FeatureDocContext context) {
        FeatureDocBuilder doc = FeatureDocBuilder.definition(context.stepCode(step));
        if (definition == null) {
            return doc.warning(ExtendedGherkinBundle.message("doc.definition.none"))
                    .location(context.location(range.getStartOffset(), null))
                    .html();
        }
        doc.description(definition.description());
        if (unavailability != null) {
            doc.warning(unavailability.kind() == GherkinGlueUnavailability.Kind.OUT_OF_REACH
                    ? ExtendedGherkinBundle.message("doc.definition.out.of.reach", unavailability.reason())
                    : ExtendedGherkinBundle.message("doc.definition.broken", unavailability.reason()));
        }
        PsiElement target = context.analysis().glue().stepResolver().apply(definition.id());
        doc.section(ExtendedGherkinBundle.message("doc.section.definition"),
                        context.glueLink(FeatureDocLinks.step(definition.id()), target))
                .section(ExtendedGherkinBundle.message("doc.section.pattern"), pattern(context, definition))
                .section(ExtendedGherkinBundle.message("doc.section.values"), values(context));
        SyntaxNode table = step.node(NodeKind.DATA_TABLE);
        SyntaxNode header = table != null ? table.node(NodeKind.ROW) : null;
        if (header != null) {
            doc.section(ExtendedGherkinBundle.message("doc.section.table"), context.glueLink(header.offset()));
        }
        SyntaxNode docString = step.node(NodeKind.DOC_STRING);
        if (docString != null) {
            SyntaxToken type = docString.token(TokenKind.DOCSTRING_CONTENT_TYPE);
            SyntaxToken fence = docString.token(TokenKind.DOCSTRING_FENCE);
            SyntaxToken named = type != null && !type.text().isBlank() ? type : fence;
            if (named != null) {
                doc.section(ExtendedGherkinBundle.message("doc.section.docstring"), context.glueLink(named.offset()));
            }
        }
        return doc.deprecated(definition.deprecatedReason())
                .location(context.location(range.getStartOffset(), null))
                .html();
    }

    /** @return the definition's pattern as written: its keyword, then its placeholders colored as values are */
    private HtmlChunk pattern(FeatureDocContext context, StepType definition) {
        List<HtmlChunk> parts = new ArrayList<>();
        String kind = definition.kind() == StepType.Kind.ANY ? "*"
                : definition.kind().name().charAt(0) + definition.kind().name().substring(1).toLowerCase(Locale.ROOT);
        parts.add(code(ExtendedGherkinSyntaxHighlighter.KEYWORD, kind));
        parts.add(text(" "));
        String pattern = definition.pattern();
        if (definition.patternKind() == StepType.PatternKind.REGEX) {
            parts.add(FeatureDocBuilder.monospace(pattern));
        } else {
            List<ParameterTypeSchema> parameterTypes = parameterTypesFor(context, definition);
            int at = 0;
            for (StepExpressionAnalysis.Highlight highlight : StepExpressionAnalysis.highlights(
                    pattern, definition.patternKind(), parameterTypes)) {
                parts.add(text(pattern.substring(at, highlight.offset())));
                parts.add(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT,
                        pattern.substring(highlight.offset(), highlight.end())));
                at = highlight.end();
            }
            parts.add(text(pattern.substring(at)));
        }
        return row(parts.toArray(HtmlChunk[]::new));
    }

    private List<ParameterTypeSchema> parameterTypesFor(FeatureDocContext context, StepType definition) {
        if (unavailability != null) {
            for (GherkinUnavailableStep candidate : context.analysis().glue().unavailableSteps()) {
                if (candidate.stepType().id().equals(definition.id())) {
                    return candidate.parameterTypes();
                }
            }
        }
        return context.language().parameterTypes();
    }

    /**
     * @return each value, leading to what reads it: its parameter type, or, for a {@code <column>}, its Examples
     *         column; empty when the step has none
     */
    private HtmlChunk values(FeatureDocContext context) {
        if (match == null) {
            return HtmlChunk.empty();
        }
        Optional<List<String>> captures = definition != null && definition.patternKind() == StepType.PatternKind.EXPRESSION
                ? context.language().stepMatcher().captures(definition)
                : Optional.empty();
        String source = context.tree().text();
        List<HtmlChunk> lines = new ArrayList<>();
        List<StepMatcher.Argument> arguments = match.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            StepMatcher.Argument argument = arguments.get(i);
            StepMatcher.Span span = argument.text();
            if (span == null || span.end() <= span.offset()) {
                lines.add(row(FeatureDocBuilder.monospace(argument.name()), grayed(" "
                        + ExtendedGherkinBundle.message("doc.value.not.given"))));
                continue;
            }
            String value = source.substring(span.offset(), span.end());
            if (isColumn(context, span)) {
                HtmlChunk styled = code(ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER, value);
                HtmlChunk column = FeatureDocLinks.resolve(context.file(), span.offset() + 1) != null
                        ? link(FeatureDocLinks.reference(span.offset() + 1), styled)
                        : styled;
                lines.add(row(column, grayed(" " + ExtendedGherkinBundle.message("doc.value.from.examples"))));
            } else {
                String placeholder = captures.isPresent() && i < captures.get().size() ? captures.get().get(i) : null;
                PsiElement paramTarget = definition != null && placeholder != null
                        ? context.analysis().glue().parameterTypeResolver().apply(definition.id(), placeholder)
                        : null;
                if (definition != null && placeholder != null && paramTarget != null) {
                    lines.add(row(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT, value), text("  "),
                            context.glueLink(FeatureDocLinks.parameterType(definition.id(), placeholder), paramTarget)));
                } else {
                    lines.add(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT, value));
                }
            }
        }
        return FeatureDocBuilder.lines(lines);
    }

    private static boolean isColumn(FeatureDocContext context, StepMatcher.Span span) {
        for (OutlineParameter parameter : context.language().parameters(context.tree())) {
            if (parameter.offset() <= span.offset() && span.end() <= parameter.end()) {
                return true;
            }
        }
        return false;
    }
}
