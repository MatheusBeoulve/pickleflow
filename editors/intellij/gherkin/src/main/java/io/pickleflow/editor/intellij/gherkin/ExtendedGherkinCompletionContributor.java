package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.completion.PlainPrefixMatcher;
import com.intellij.codeInsight.completion.PrefixMatcher;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.completion.impl.CamelHumpMatcher;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.codeInsight.template.Expression;
import com.intellij.codeInsight.template.Template;
import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.codeInsight.template.impl.ConstantNode;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.util.ui.NamedColorUtil;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Completions;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;

/**
 * Provides context-aware Gherkin completions (keywords, {@code @Meta} tags, attributes, enum/boolean values,
 * {@code <column>} outline parameters, variables, directives, DocString types, and contributed step definitions).
 *
 * <p>The shared syntax module decides which items fit and in what order; this keeps that order, matches typed text
 * ignoring case (tag names, attributes and values also by the starts of their words or, from two letters on, anywhere
 * in them, as the syntax module does), and inserts an item with tab stops, such as a step or a tag with its required
 * attributes, as a live template whose values are filled in with Tab.</p>
 */
public final class ExtendedGherkinCompletionContributor extends CompletionContributor {

    /** Below every other item: glue the feature cannot use comes last. */
    private static final double UNAVAILABLE_PRIORITY = -1_000;

    /** Step completion pops up on its own after a step keyword and the space after it. */
    @SuppressWarnings("deprecation") // IntelliJ 2024.3 still dispatches CompletionContributor.invokeAutoPopup
    @Override
    public boolean invokeAutoPopup(@NotNull PsiElement position, char typeChar) {
        if (typeChar != ' ' || !(position.getContainingFile() instanceof ExtendedGherkinFile)) {
            return false;
        }
        IElementType type = position.getNode().getElementType();
        for (TokenKind kind : TokenKind.values()) {
            if (kind.stepKeyword() != null && type.equals(ExtendedGherkinTokenTypes.tokenType(kind))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters, @NotNull CompletionResultSet result) {
        PsiFile originalFile = parameters.getOriginalFile();
        if (!(originalFile instanceof ExtendedGherkinFile)) {
            return;
        }
        // the document as the user sees it, without the identifier completion slips into its copy
        String text = parameters.getEditor().getDocument().getText();
        int caret = Math.min(parameters.getOffset(), text.length());

        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(originalFile.getProject()).analyzeText(originalFile, text);
        List<Completions.Item> items = analysis.language().complete(analysis.tree(), caret);
        boolean steps = false;
        for (int i = 0; i < items.size(); i++) {
            Completions.Item item = items.get(i);
            steps |= item.kind() == Completions.Kind.STEP;
            add(result, item, text, caret, lookup(item), items.size() - i);
        }

        // glue that exists but that the feature cannot use: on a second completion, greyed and last
        UnavailableGlue unavailable = analysis.unavailable();
        if (!unavailable.isEmpty()) {
            List<UnavailableGlue.StepCompletion> unavailableSteps = unavailable.completeSteps(analysis.tree(), caret);
            List<UnavailableGlue.ContentTypeCompletion> contentTypes =
                    unavailable.completeDocStringTypes(analysis.tree(), caret);
            if (!unavailableSteps.isEmpty() || !contentTypes.isEmpty()) {
                if (parameters.getInvocationCount() < 2) {
                    String shortcut = KeymapUtil.getFirstKeyboardShortcutText(IdeActions.ACTION_CODE_COMPLETION);
                    result.addLookupAdvertisement(shortcut.isEmpty()
                            ? ExtendedGherkinBundle.message("completion.unavailable.advertisement.no.shortcut")
                            : ExtendedGherkinBundle.message("completion.unavailable.advertisement", shortcut));
                } else {
                    int rank = 0;
                    for (UnavailableGlue.StepCompletion step : unavailableSteps) {
                        steps = true;
                        add(result, step.item(), text, caret,
                                unavailableLookup(step.item(), step.unavailability()), UNAVAILABLE_PRIORITY - rank++);
                    }
                    for (UnavailableGlue.ContentTypeCompletion contentType : contentTypes) {
                        add(result, contentType.item(), text, caret,
                                unavailableLookup(contentType.item(), contentType.unavailability()),
                                UNAVAILABLE_PRIORITY - rank++);
                    }
                }
            }
        }
        if (steps) {
            // step text holds values the lookup strings do not, so the syntax module matches it on every keystroke
            result.restartCompletionOnAnyPrefixChange();
        }
        result.stopHere();
    }

    private static LookupElementBuilder lookup(Completions.Item item) {
        String presentable = item.kind() == Completions.Kind.STEP && !item.tabStops().isEmpty()
                ? firstLine(item.insertText())
                : item.label();
        LookupElementBuilder builder = LookupElementBuilder.create(item.insertText())
                .withPresentableText(presentable)
                .withLookupString(item.label())
                .withLookupString(item.label().strip())
                .withTypeText(item.detail(), true)
                .withStrikeoutness(item.deprecated());
        if (item.kind() == Completions.Kind.STEP && !presentable.equals(item.label())) {
            builder = builder.withTailText("  " + item.label(), true);
        } else if (!item.tail().isEmpty()) {
            builder = builder.withTailText(item.tail().startsWith("(") || item.tail().startsWith(":")
                    ? item.tail()
                    : "  " + item.tail(), true);
        }
        if (item.kind() == Completions.Kind.KEYWORD) {
            builder = builder.bold();
        }
        return builder;
    }

    /** An item of glue the feature cannot use: in the theme's inactive text color, saying why it is unavailable. */
    private static LookupElementBuilder unavailableLookup(Completions.Item item,
                                                          GherkinGlueUnavailability unavailability) {
        return lookup(item)
                .withItemTextForeground(NamedColorUtil.getInactiveTextColor())
                .withTailText(unavailability.kind() == GherkinGlueUnavailability.Kind.OUT_OF_REACH
                        ? "  " + ExtendedGherkinBundle.message("completion.unavailable.out.of.reach")
                        : "  " + ExtendedGherkinBundle.message("completion.unavailable.broken"), true)
                .withTypeText(unavailability.reason(), true);
    }

    private static void add(CompletionResultSet result, Completions.Item item, String text, int caret,
                            LookupElementBuilder lookup, double priority) {
        int prefixStart = Math.max(0, Math.min(item.offset(), caret));
        String prefix = text.substring(prefixStart, caret);
        int tailDelta = Math.max(0, item.end() - caret);
        LookupElementBuilder element = lookup.withInsertHandler((context, ignored) -> {
            Document document = context.getDocument();
            if (tailDelta > 0) {
                int tail = context.getTailOffset();
                int limit = Math.min(document.getTextLength(), tail + tailDelta);
                if (limit > tail) {
                    document.deleteString(tail, limit);
                }
            }
            int start = context.getStartOffset();
            if (prefixStart < start && start <= document.getTextLength()) {
                // IntelliJ replaces only the identifier it sees; the item replaces all it was asked for
                String leftover = document.getText(new TextRange(prefixStart, start));
                if (!leftover.isEmpty() && (item.kind() == Completions.Kind.STEP || isTagPart(item)
                        || item.insertText().toLowerCase(Locale.ROOT).startsWith(leftover.toLowerCase(Locale.ROOT)))) {
                    document.deleteString(prefixStart, start);
                    start = prefixStart;
                }
            }
            if (item.kind() == Completions.Kind.STEP && context.getCompletionChar() == Lookup.REPLACE_SELECT_CHAR) {
                // Tab replaces: the step chosen takes the place of all of the step's text, not only what was typed
                int tail = context.getTailOffset();
                int lineEnd = document.getLineEndOffset(document.getLineNumber(tail));
                if (lineEnd > tail) {
                    document.deleteString(tail, lineEnd);
                }
            }
            if (!item.tabStops().isEmpty()) {
                startTemplate(context, item, start);
            }
        });
        PrefixMatcher matcher = item.kind() == Completions.Kind.STEP
                ? new AnyPrefixMatcher(prefix)
                : isTagPart(item) ? new TagPartMatcher(prefix) : new CamelHumpMatcher(prefix, false);
        result.withPrefixMatcher(matcher).addElement(PrioritizedLookupElement.withPriority(element, priority));
    }

    /** Replaces the inserted text with a live template whose tab stops the user fills in, in order. */
    private static void startTemplate(InsertionContext context, Completions.Item item, int start) {
        Document document = context.getDocument();
        int end = Math.min(document.getTextLength(), start + item.insertText().length());
        document.deleteString(start, end);
        context.getEditor().getCaretModel().moveToOffset(start);
        PsiDocumentManager.getInstance(context.getProject()).doPostponedOperationsAndUnblockDocument(document);
        context.setAddCompletionChar(false);

        TemplateManager manager = TemplateManager.getInstance(context.getProject());
        Template template = manager.createTemplate("", "");
        template.setToReformat(false);
        template.setToIndent(false);
        String text = item.insertText();
        int at = 0;
        int index = 0;
        for (Completions.TabStop stop : item.tabStops()) {
            template.addTextSegment(text.substring(at, stop.offset()));
            String value = text.substring(stop.offset(), stop.end());
            ConstantNode node = new ConstantNode(value);
            Expression expression = stop.choices().isEmpty() ? node : node.withLookupStrings(stop.choices());
            template.addVariable("ARG" + index++, expression, expression, true);
            at = stop.end();
        }
        template.addTextSegment(text.substring(at));
        template.addEndVariable();
        manager.startTemplate(context.getEditor(), template);
    }

    private static boolean isTagPart(Completions.Item item) {
        return item.kind() == Completions.Kind.TAG || item.kind() == Completions.Kind.ATTRIBUTE
                || item.kind() == Completions.Kind.VALUE;
    }

    private static String firstLine(String text) {
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    /**
     * Matches a tag name, attribute or value as the syntax module does, so typing on keeps what it offered: by camel
     * humps ({@code rp} for {@code @RetryPolicy}) or, from two letters on, anywhere in it ({@code pol}); a tag's
     * {@code @} and a value's opening quote aside.
     */
    private static final class TagPartMatcher extends PrefixMatcher {

        private final String bare;
        private final CamelHumpMatcher camelHumps;

        TagPartMatcher(String prefix) {
            super(prefix);
            this.bare = bare(prefix);
            this.camelHumps = new CamelHumpMatcher(bare, false);
        }

        @Override
        public boolean prefixMatches(@NotNull String name) {
            String candidate = bare(name);
            return camelHumps.prefixMatches(candidate) || (bare.length() >= 2
                    && candidate.toLowerCase(Locale.ROOT).contains(bare.toLowerCase(Locale.ROOT)));
        }

        @Override
        public boolean isStartMatch(String name) {
            return camelHumps.isStartMatch(bare(name));
        }

        @Override
        public int matchingDegree(String name) {
            return camelHumps.matchingDegree(bare(name));
        }

        @Override
        public @NotNull PrefixMatcher cloneWithPrefix(@NotNull String prefix) {
            return new TagPartMatcher(prefix);
        }

        private static String bare(String text) {
            String bare = text.startsWith("@") ? text.substring(1) : text;
            return bare.startsWith("\"") || bare.startsWith("'") ? bare.substring(1) : bare;
        }
    }

    /** Accepts every item: the syntax module already chose the steps that fit what was typed, values included. */
    private static final class AnyPrefixMatcher extends PlainPrefixMatcher {

        AnyPrefixMatcher(String prefix) {
            super(prefix);
        }

        @Override
        public boolean prefixMatches(@NotNull String name) {
            return true;
        }

        @Override
        public boolean isStartMatch(@NotNull String name) {
            return true;
        }

        @Override
        public @NotNull PrefixMatcher cloneWithPrefix(@NotNull String prefix) {
            return new AnyPrefixMatcher(prefix);
        }
    }
}
