package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.util.PsiTreeUtil;
import io.github.pickleflow.gherkin.syntax.QueryAnalysis;
import io.github.pickleflow.gherkin.syntax.StepExpressionAnalysis;

/**
 * Provides code completion inside step pattern strings ({@code {int}}, custom {@code @ParameterType}s) and
 * {@code @Where("...")} tag query strings, in any JVM language UAST reads (Java, Kotlin, Groovy).
 */
public final class AnnotationStringCompletionContributor extends CompletionContributor {

    @Override
    public void fillCompletionVariants(CompletionParameters parameters,
                                       CompletionResultSet result) {
        // the string as written, in the original file: a language may make the copy completion reads from no longer
        // plain text, as Kotlin's dummy identifier does in a string template; the caret is at the same offset in both
        PsiElement original = parameters.getOriginalPosition();
        PsiLanguageInjectionHost host = PsiTreeUtil.getParentOfType(
                original != null ? original : parameters.getPosition(), PsiLanguageInjectionHost.class, false);
        AnnotationStrings.Literal literal = host != null ? AnnotationStrings.literal(host) : null;
        AnnotationStrings.Target target = literal != null ? AnnotationStrings.resolve(literal) : null;
        if (host == null || literal == null || target == null) {
            return;
        }

        int caret = parameters.getOffset();
        int literalStart = host.getTextRange().getStartOffset();
        int relCaret = literal.valueOffset(Math.max(0, caret - literalStart));
        String dummy = CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED;

        if (target instanceof AnnotationStrings.StepPatternTarget stepTarget) {
            String cleaned = stripDummy(stepTarget.pattern(), dummy);
            int clampedCaret = Math.min(relCaret, cleaned.length());
            for (StepExpressionAnalysis.Completion item : StepExpressionAnalysis.completions(
                    cleaned, clampedCaret, stepTarget.parameterTypes())) {
                addLookupItem(result, item.label(), item.insertText(), item.detail(),
                        cleaned, clampedCaret, item.offset(), item.end(), literalStart, literal);
            }
        } else if (target instanceof AnnotationStrings.WhereQueryTarget queryTarget) {
            String cleaned = stripDummy(queryTarget.query(), dummy);
            int clampedCaret = Math.min(relCaret, cleaned.length());
            for (QueryAnalysis.Completion item : QueryAnalysis.completions(
                    cleaned, clampedCaret, queryTarget.tagTypes())) {
                addLookupItem(result, item.label(), item.insertText(), item.detail(),
                        cleaned, clampedCaret, item.offset(), item.end(), literalStart, literal);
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
                                      AnnotationStrings.Literal literal) {
        int prefixStart = Math.max(0, Math.min(itemOffset, clampedCaret));
        String prefix = cleanedValue.substring(prefixStart, clampedCaret);
        int tailDelta = Math.max(0, itemEnd - clampedCaret);
        int inHost = literal.escaper().getOffsetInHost(prefixStart, literal.valueRange());
        int docReplaceStart = inHost >= 0 ? literalStart + inHost : -1;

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
