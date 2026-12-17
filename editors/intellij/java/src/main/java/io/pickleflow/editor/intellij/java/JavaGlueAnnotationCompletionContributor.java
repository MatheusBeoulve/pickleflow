package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import org.jetbrains.annotations.NotNull;

/**
 * Provides code completion inside Java step pattern strings ({@code {int}}, custom {@code @ParameterType}s) and
 * {@code @Where("...")} tag query strings.
 */
public final class JavaGlueAnnotationCompletionContributor extends CompletionContributor {

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters,
                                       @NotNull CompletionResultSet result) {
        PsiLiteralExpression literal = PsiTreeUtil.getParentOfType(parameters.getPosition(),
                PsiLiteralExpression.class, false);
        if (literal == null) {
            return;
        }
        JavaAnnotationStrings.Target target = JavaAnnotationStrings.resolve(literal);
        if (target == null) {
            return;
        }

        int caret = parameters.getOffset();
        int literalStart = literal.getTextRange().getStartOffset();
        String literalText = literal.getText();
        int relCaret = JavaAnnotationStrings.valueOffsetInLiteral(literalText,
                Math.max(0, caret - literalStart));
        String dummy = CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED;

        if (target instanceof JavaAnnotationStrings.StepPatternTarget stepTarget) {
            String cleaned = stripDummy(stepTarget.pattern(), dummy);
            int clampedCaret = Math.min(relCaret, cleaned.length());
            for (StepExpressionAnalysis.Completion item : StepExpressionAnalysis.completions(
                    cleaned, clampedCaret, stepTarget.parameterTypes())) {
                addLookupItem(result, item.label(), item.insertText(), item.detail(),
                        cleaned, clampedCaret, item.offset(), item.end(), literalStart, literalText);
            }
        } else if (target instanceof JavaAnnotationStrings.WhereQueryTarget queryTarget) {
            String cleaned = stripDummy(queryTarget.query(), dummy);
            int clampedCaret = Math.min(relCaret, cleaned.length());
            for (QueryAnalysis.Completion item : QueryAnalysis.completions(
                    cleaned, clampedCaret, queryTarget.tagTypes())) {
                addLookupItem(result, item.label(), item.insertText(), item.detail(),
                        cleaned, clampedCaret, item.offset(), item.end(), literalStart, literalText);
            }
        }
    }

    private static String stripDummy(String text, String dummy) {
        int idx = text.indexOf(dummy);
        return idx >= 0 ? text.substring(0, idx) + text.substring(idx + dummy.length()) : text;
    }

    private static void addLookupItem(CompletionResultSet result,
                                      String label,
                                      String insertText,
                                      String detail,
                                      String cleanedValue,
                                      int clampedCaret,
                                      int itemOffset,
                                      int itemEnd,
                                      int literalStart,
                                      String literalText) {
        int prefixStart = Math.max(0, Math.min(itemOffset, clampedCaret));
        String prefix = cleanedValue.substring(prefixStart, clampedCaret);
        int tailDelta = Math.max(0, itemEnd - clampedCaret);
        int docReplaceStart = literalStart + JavaAnnotationStrings.sourceOffsetInLiteral(literalText, prefixStart);

        LookupElementBuilder element = LookupElementBuilder.create(insertText)
                .withPresentableText(label)
                .withLookupString(label)
                .withTypeText(detail, true)
                .withInsertHandler((ctx, ignored) -> {
                    if (tailDelta > 0) {
                        int tail = ctx.getTailOffset();
                        int limit = Math.min(ctx.getDocument().getTextLength(), tail + tailDelta);
                        if (limit > tail) {
                            ctx.getDocument().deleteString(tail, limit);
                        }
                    }
                    int startOffset = ctx.getStartOffset();
                    if (docReplaceStart >= 0 && docReplaceStart < startOffset
                            && startOffset <= ctx.getDocument().getTextLength()) {
                        String leftover = ctx.getDocument().getText(new TextRange(docReplaceStart, startOffset));
                        if (!leftover.isEmpty() && insertText.startsWith(leftover)) {
                            ctx.getDocument().deleteString(docReplaceStart, startOffset);
                        }
                    }
                });
        result.withPrefixMatcher(prefix).addElement(element);
    }
}
