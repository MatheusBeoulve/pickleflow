package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Completions;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Provides context-aware Gherkin completions (keywords, {@code @Meta} tags, attributes, enum/boolean values,
 * {@code <column>} outline parameters, variables, directives, DocString types, and Java step definitions).
 */
public final class ExtendedGherkinCompletionContributor extends CompletionContributor {

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters, @NotNull CompletionResultSet result) {
        PsiFile originalFile = parameters.getOriginalFile();
        if (!(originalFile instanceof ExtendedGherkinFile)) {
            return;
        }
        String copyText = parameters.getPosition().getContainingFile().getText();
        int caret = parameters.getOffset();
        String dummy = CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED;
        String cleanedText;
        if (caret >= 0 && caret + dummy.length() <= copyText.length() && copyText.startsWith(dummy, caret)) {
            cleanedText = copyText.substring(0, caret) + copyText.substring(caret + dummy.length());
        } else {
            int dummyAt = copyText.indexOf(dummy);
            if (dummyAt >= 0) {
                cleanedText = copyText.substring(0, dummyAt) + copyText.substring(dummyAt + dummy.length());
                if (caret > dummyAt) {
                    caret = Math.max(dummyAt, caret - dummy.length());
                }
            } else {
                cleanedText = copyText;
            }
        }

        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(originalFile.getProject())
                        .analyzeText(originalFile.getProject(), originalFile, cleanedText);
        List<Completions.Item> items = analysis.language().complete(analysis.tree(), caret);
        for (Completions.Item item : items) {
            int prefixStart = Math.max(0, Math.min(item.offset(), caret));
            String prefix = cleanedText.substring(prefixStart, caret);
            LookupElementBuilder element = LookupElementBuilder.create(item.insertText())
                    .withPresentableText(item.label())
                    .withLookupString(item.label())
                    .withTypeText(item.detail(), true)
                    .withStrikeoutness(item.deprecated());
            int tailDelta = Math.max(0, item.end() - caret);
            element = element.withInsertHandler((context, ignored) -> {
                if (tailDelta > 0) {
                    int tail = context.getTailOffset();
                    int limit = Math.min(context.getDocument().getTextLength(), tail + tailDelta);
                    if (limit > tail) {
                        context.getDocument().deleteString(tail, limit);
                    }
                }
                int startOffset = context.getStartOffset();
                if (prefixStart >= 0 && prefixStart < startOffset
                        && startOffset <= context.getDocument().getTextLength()) {
                    String leftover = context.getDocument().getText(new TextRange(prefixStart, startOffset));
                    if (!leftover.isEmpty() && item.insertText().startsWith(leftover)) {
                        context.getDocument().deleteString(prefixStart, startOffset);
                    }
                }
            });
            result.withPrefixMatcher(prefix).addElement(element);
        }
    }
}
