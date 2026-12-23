package io.pickleflow.editor.intellij.java;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import org.jspecify.annotations.Nullable;

/**
 * Highlights the step expression patterns ({@code @Given("...")}) and tag query expressions ({@code @Where("...")})
 * of Java sources, and checks a query against the tag types the glue rules read: where its syntax is broken, which
 * tags and attributes no {@code @Meta} type declares. What the rules find wrong with glue is
 * {@link JavaGlueProblemAnnotator}'s to show.
 */
public final class JavaGlueAnnotationAnnotator implements Annotator {

    @Override
    public void annotate(PsiElement element, AnnotationHolder holder) {
        if (!(element instanceof PsiLiteralExpression literal)) {
            return;
        }
        JavaAnnotationStrings.Target target = JavaAnnotationStrings.resolve(literal);
        if (target == null) {
            return;
        }
        String literalText = literal.getText();
        int literalStart = literal.getTextRange().getStartOffset();

        if (target instanceof JavaAnnotationStrings.StepPatternTarget stepTarget) {
            // read with what serves the step and what its author meant, so every placeholder shows as one; what is
            // wrong with the pattern is the glue rules' to say (JavaGlueProblemAnnotator)
            for (StepExpressionAnalysis.Highlight h : StepExpressionAnalysis.highlights(
                    stepTarget.pattern(), stepTarget.patternKind(), stepTarget.readWith())) {
                TextRange range = mapRange(literalStart, literalText, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(DefaultLanguageHighlighterColors.PARAMETER)
                            .create();
                }
            }
        } else if (target instanceof JavaAnnotationStrings.WhereQueryTarget queryTarget) {
            for (QueryAnalysis.Highlight h : QueryAnalysis.highlights(queryTarget.query())) {
                TextRange range = mapRange(literalStart, literalText, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(queryHighlightKey(h.kind()))
                            .create();
                }
            }
            for (QueryAnalysis.Issue issue : QueryAnalysis.validate(queryTarget.query(), queryTarget.tagTypes())) {
                TextRange range = mapIssueRange(literal.getTextRange(), literalStart, literalText,
                        issue.offset(), issue.end());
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

    private static @Nullable TextRange mapRange(int literalStart, String literalText, int relStart, int relEnd) {
        int start = JavaAnnotationStrings.sourceOffsetInLiteral(literalText, relStart);
        int end = JavaAnnotationStrings.sourceOffsetInLiteral(literalText, relEnd);
        return end > start ? TextRange.create(literalStart + start, literalStart + end) : null;
    }

    private static TextRange mapIssueRange(TextRange fallback,
                                           int literalStart,
                                           String literalText,
                                           int relStart,
                                           int relEnd) {
        TextRange mapped = mapRange(literalStart, literalText, relStart, relEnd);
        return mapped != null ? mapped : fallback;
    }
}
