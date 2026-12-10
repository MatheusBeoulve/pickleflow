package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.grayed;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.link;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.row;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A step: written as in the editor, documented by the definition it matches, with a link to that definition, to the
 * parameter type of each value, and to what converts its table or DocString. A step only a definition out of the
 * feature's reach matches is documented by that definition too, saying why the feature cannot use it; a step nothing
 * matches says so, so that every step has documentation a link can lead to.
 */
final class StepDoc implements FeatureDocSubject {

    /** A placeholder of a step expression, such as {@code {sku}}. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[^{}]*}");

    private final SyntaxNode step;
    private final @Nullable StepType definition;
    private final @Nullable StepMatcher.Match match;
    private final @Nullable GherkinGlueUnavailability unavailability;
    private final TextRange range;
    private final String title;

    private StepDoc(SyntaxNode step, @Nullable StepType definition, @Nullable StepMatcher.Match match,
                    @Nullable GherkinGlueUnavailability unavailability, String source) {
        this.step = step;
        this.definition = definition;
        this.match = match;
        this.unavailability = unavailability;
        SyntaxToken keyword = step.keyword();
        SyntaxToken text = step.token(TokenKind.STEP_TEXT);
        int start = keyword != null ? keyword.offset() : step.offset();
        int end = text != null ? text.end() : start;
        this.range = new TextRange(start, end);
        this.title = source.substring(start, end).strip();
    }

    /** @return the step at {@code offset} and the definition it matches, if any; {@code null} when there is no step */
    static @Nullable StepDoc at(@NotNull FeatureDocContext context, int offset) {
        SyntaxNode step = null;
        for (SyntaxNode node : context.tree().nodesAt(offset)) {
            if (node.kind() == NodeKind.STEP) {
                step = node;
            }
        }
        if (step == null) {
            return null;
        }
        String source = context.tree().text();
        Optional<StepMatcher.Match> match = context.language().matchedStepAt(context.tree(), step.offset());
        if (match.isPresent()) {
            return new StepDoc(step, match.get().stepType(), match.get(), null, source);
        }
        SyntaxNode found = step;
        return context.analysis().unavailable().stepAt(context.tree(), step.offset())
                .map(unavailable -> new StepDoc(found, unavailable.step(), null, unavailable.unavailability(), source))
                .orElseGet(() -> new StepDoc(found, null, null, null, source));
    }

    @Override
    public @NotNull TextRange range() {
        return range;
    }

    @Override
    public @NotNull String title() {
        return title;
    }

    @Override
    public @NotNull Icon icon() {
        return AllIcons.Nodes.Function;
    }

    /** The definition the step matches, reachable or not; none for a step nothing matches. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return definition == null ? null : context.sourceOfReference(textOffset(context));
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        return title + " — " + context.locationText(range.getStartOffset(), null);
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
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
        doc.section(ExtendedGherkinBundle.message("doc.section.definition"), context.glueLink(textOffset(context)))
                .section(ExtendedGherkinBundle.message("doc.section.pattern"), pattern(definition))
                .section(ExtendedGherkinBundle.message("doc.section.values"), values(context));
        SyntaxNode table = step.node(NodeKind.DATA_TABLE);
        SyntaxNode header = table != null ? table.node(NodeKind.ROW) : null;
        if (header != null) {
            doc.section(ExtendedGherkinBundle.message("doc.section.table"), context.glueLink(header.offset() + 1));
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
    private HtmlChunk pattern(StepType definition) {
        List<HtmlChunk> parts = new ArrayList<>();
        String kind = definition.kind() == StepType.Kind.ANY ? "*"
                : definition.kind().name().charAt(0) + definition.kind().name().substring(1).toLowerCase(Locale.ROOT);
        parts.add(code(ExtendedGherkinSyntaxHighlighter.KEYWORD, kind));
        parts.add(text(" "));
        String pattern = definition.pattern();
        if (definition.patternKind() == StepType.PatternKind.REGEX) {
            parts.add(FeatureDocBuilder.monospace(pattern));
        } else {
            Matcher placeholder = PLACEHOLDER.matcher(pattern);
            int at = 0;
            while (placeholder.find()) {
                parts.add(text(pattern.substring(at, placeholder.start())));
                parts.add(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT, placeholder.group()));
                at = placeholder.end();
            }
            parts.add(text(pattern.substring(at)));
        }
        return row(parts.toArray(HtmlChunk[]::new));
    }

    /**
     * @return each value, leading to what reads it: its parameter type, or, for a {@code <column>}, its Examples
     *         column; empty when the step has none
     */
    private HtmlChunk values(FeatureDocContext context) {
        if (match == null) {
            return HtmlChunk.empty();
        }
        String source = context.tree().text();
        List<HtmlChunk> lines = new ArrayList<>();
        for (StepMatcher.Argument argument : match.arguments()) {
            StepMatcher.Span span = argument.text();
            if (span == null || span.end() <= span.offset()) {
                lines.add(row(FeatureDocBuilder.monospace(argument.name()), grayed(" "
                        + ExtendedGherkinBundle.message("doc.value.not.given"))));
                continue;
            }
            String value = source.substring(span.offset(), span.end());
            if (isColumn(context, span)) {
                lines.add(row(link(FeatureDocLinks.reference(span.offset() + 1),
                                code(ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER, value)),
                        grayed(" " + ExtendedGherkinBundle.message("doc.value.from.examples"))));
            } else {
                lines.add(row(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT, value), text("  "),
                        context.glueLink(span.offset())));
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

    /**
     * @return an offset in the step's text that is in none of its values or {@code <column>}s, where Ctrl+click goes to
     *         its definition; the text's start when there is none
     */
    private int textOffset(FeatureDocContext context) {
        SyntaxToken text = step.token(TokenKind.STEP_TEXT);
        if (text == null) {
            return range.getStartOffset();
        }
        List<TextRange> taken = new ArrayList<>();
        if (match != null) {
            for (StepMatcher.Argument argument : match.arguments()) {
                if (argument.text() != null) {
                    taken.add(new TextRange(argument.text().offset(), argument.text().end()));
                }
            }
        }
        for (OutlineParameter parameter : context.language().parameters(context.tree())) {
            taken.add(new TextRange(parameter.offset(), parameter.end()));
        }
        for (int offset = text.offset(); offset < text.end(); offset++) {
            int at = offset;
            if (taken.stream().noneMatch(span -> span.containsOffset(at) && at < span.getEndOffset())) {
                return offset;
            }
        }
        return text.offset();
    }
}
