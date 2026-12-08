package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionUtilCore;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import com.intellij.ui.JBColor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Completions;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Provides context-aware Gherkin completions (keywords, {@code @Meta} tags, attributes, enum/boolean values,
 * {@code <column>} outline parameters, variables, directives, DocString types, and contributed step definitions).
 */
public final class ExtendedGherkinCompletionContributor extends CompletionContributor {

    /** Below every other item: glue the feature cannot use comes last. */
    private static final double UNAVAILABLE_PRIORITY = -1_000;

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
                        .analyzeText(originalFile, cleanedText);
        List<Completions.Item> items = analysis.language().complete(analysis.tree(), caret);
        for (Completions.Item item : items) {
            add(result, item, cleanedText, caret, lookup(item), 0);
        }

        // glue that exists but that the feature cannot use: on a second completion, greyed and last
        UnavailableGlue unavailable = analysis.unavailable();
        if (unavailable.isEmpty()) {
            return;
        }
        List<UnavailableGlue.StepCompletion> steps = unavailable.completeSteps(analysis.tree(), caret);
        List<UnavailableGlue.ContentTypeCompletion> contentTypes =
                unavailable.completeDocStringTypes(analysis.tree(), caret);
        if (steps.isEmpty() && contentTypes.isEmpty()) {
            return;
        }
        if (parameters.getInvocationCount() < 2) {
            String shortcut = KeymapUtil.getFirstKeyboardShortcutText(IdeActions.ACTION_CODE_COMPLETION);
            result.addLookupAdvertisement("Press " + (shortcut.isEmpty() ? "completion" : shortcut)
                    + " again to also see glue that does not reach this feature");
            return;
        }
        for (UnavailableGlue.StepCompletion step : steps) {
            add(result, step.item(), cleanedText, caret, unavailableLookup(step.item(), step.unavailability()),
                    UNAVAILABLE_PRIORITY);
        }
        for (UnavailableGlue.ContentTypeCompletion contentType : contentTypes) {
            add(result, contentType.item(), cleanedText, caret,
                    unavailableLookup(contentType.item(), contentType.unavailability()), UNAVAILABLE_PRIORITY);
        }
    }

    private static LookupElementBuilder lookup(Completions.Item item) {
        return LookupElementBuilder.create(item.insertText())
                .withPresentableText(item.label())
                .withLookupString(item.label())
                .withTypeText(item.detail(), true)
                .withStrikeoutness(item.deprecated());
    }

    /** An item of glue the feature cannot use: grey, saying why it is unavailable. */
    private static LookupElementBuilder unavailableLookup(Completions.Item item,
                                                          GherkinGlueUnavailability unavailability) {
        return lookup(item)
                .withItemTextForeground(JBColor.GRAY)
                .withTailText(unavailability.kind() == GherkinGlueUnavailability.Kind.OUT_OF_REACH
                        ? "  does not reach this feature"
                        : "  cannot be used", true)
                .withTypeText(unavailability.reason(), true);
    }

    private static void add(CompletionResultSet result, Completions.Item item, String cleanedText, int caret,
                            LookupElementBuilder lookup, double priority) {
        int prefixStart = Math.max(0, Math.min(item.offset(), caret));
        String prefix = cleanedText.substring(prefixStart, caret);
        int tailDelta = Math.max(0, item.end() - caret);
        LookupElementBuilder element = lookup.withInsertHandler((context, ignored) -> {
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
        result.withPrefixMatcher(prefix).addElement(priority == 0
                ? element
                : PrioritizedLookupElement.withPriority(element, priority));
    }
}
