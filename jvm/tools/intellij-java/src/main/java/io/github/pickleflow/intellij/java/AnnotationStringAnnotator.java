package io.github.pickleflow.intellij.java;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.QueryAnalysis;
import io.github.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import org.jspecify.annotations.Nullable;

/**
 * Highlights the step expression patterns ({@code @Given("...")}) and tag query expressions ({@code @Where("...")})
 * of JVM sources (Java, Kotlin, Groovy: any string UAST reads as a {@code UInjectionHost}), and checks a query
 * against the tag types the glue rules read: where its syntax is broken, which tags and attributes no {@code @Meta}
 * type declares. What the rules find wrong with glue is
 * {@link GlueProblemInspection}'s to show.
 */
public final class AnnotationStringAnnotator implements Annotator {

    @Override
    public void annotate(PsiElement element, AnnotationHolder holder) {
        AnnotationStrings.Literal literal = AnnotationStrings.literal(element);
        AnnotationStrings.Target target = literal != null ? AnnotationStrings.resolve(literal) : null;
        if (literal == null || target == null) {
            return;
        }
        int literalStart = element.getTextRange().getStartOffset();

        if (target instanceof AnnotationStrings.StepPatternTarget stepTarget) {
            // read with what serves the step and what its author meant, so every placeholder shows as one; what is
            // wrong with the pattern is the glue rules' to say (GlueProblemInspection)
            for (StepExpressionAnalysis.Highlight h : StepExpressionAnalysis.highlights(
                    stepTarget.pattern(), stepTarget.patternKind(), stepTarget.readWith())) {
                TextRange range = mapRange(literal, literalStart, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(DefaultLanguageHighlighterColors.PARAMETER)
                            .create();
                }
            }
        } else if (target instanceof AnnotationStrings.WhereQueryTarget queryTarget) {
            for (QueryAnalysis.Highlight h : QueryAnalysis.highlights(queryTarget.query())) {
                TextRange range = mapRange(literal, literalStart, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(queryHighlightKey(h.kind()))
                            .create();
                }
            }
            QueryAnalysis.UnknownTags unknownTags = ExtendedGherkinLanguageService
                    .getInstance(element.getProject())
                    .tagPolicy()
                    .unknownQueryTags();
            for (QueryAnalysis.Issue issue : QueryAnalysis.validate(
                    queryTarget.query(), queryTarget.tagTypes(), unknownTags)) {
                TextRange mapped = mapRange(literal, literalStart, issue.offset(), issue.end());
                TextRange range = mapped != null ? mapped : element.getTextRange();
                HighlightSeverity severity = issue.severity() == Diagnostic.Severity.WARNING
                        ? HighlightSeverity.WARNING
                        : HighlightSeverity.ERROR;
                holder.newAnnotation(severity, issue.message()).range(range).create();
            }
        }
    }

    private static TextAttributesKey queryHighlightKey(QueryAnalysis.HighlightKind kind) {
        return switch (kind) {
            case TAG -> DefaultLanguageHighlighterColors.METADATA;
            case ATTRIBUTE -> DefaultLanguageHighlighterColors.INSTANCE_FIELD;
            case OPERATOR -> DefaultLanguageHighlighterColors.OPERATION_SIGN;
            case KEYWORD -> DefaultLanguageHighlighterColors.KEYWORD;
            case VALUE -> DefaultLanguageHighlighterColors.CONSTANT;
            case PUNCTUATION -> DefaultLanguageHighlighterColors.PARENTHESES;
        };
    }

    private static @Nullable TextRange mapRange(AnnotationStrings.Literal literal, int literalStart, int start,
                                                int end) {
        TextRange range = literal.sourceRange(start, end);
        return range != null ? range.shiftRight(literalStart) : null;
    }
}
