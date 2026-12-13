package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.spellchecker.inspections.PlainTextSplitter;
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy;
import com.intellij.spellchecker.tokenizer.TokenConsumer;
import com.intellij.spellchecker.tokenizer.Tokenizer;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.ProseRanges;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Restricts spellchecking to human prose ranges computed by {@link ProseRanges}, skipping tags, directives,
 * {@code ${...}} / {@code #{...}} expressions, and {@code <placeholder>} parameters.
 */
public final class ExtendedGherkinSpellcheckingStrategy extends SpellcheckingStrategy {

    private static final Tokenizer<PsiElement> PROSE_TOKENIZER = new Tokenizer<>() {
        @Override
        public void tokenize(@NotNull PsiElement element, @NotNull TokenConsumer consumer) {
            PsiFile file = element.getContainingFile();
            if (!(file instanceof ExtendedGherkinFile)) {
                return;
            }
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            List<ProseRanges.Range> prose = analysis.language().proseRanges(analysis.tree());
            TextRange elemRange = element.getTextRange();
            String text = element.getText();
            for (ProseRanges.Range range : prose) {
                if (range.end() <= elemRange.getStartOffset()) {
                    continue;
                }
                if (range.offset() >= elemRange.getEndOffset()) {
                    break;
                }
                int relStart = Math.max(0, range.offset() - elemRange.getStartOffset());
                int relEnd = Math.min(text.length(), range.end() - elemRange.getStartOffset());
                if (relEnd > relStart) {
                    consumer.consumeToken(element, text, false, 0,
                            TextRange.create(relStart, relEnd), PlainTextSplitter.getInstance());
                }
            }
        }
    };

    @Override
    public @NotNull Tokenizer<?> getTokenizer(PsiElement element) {
        if (element == null || element.getFirstChild() != null) {
            return EMPTY_TOKENIZER;
        }
        IElementType type = element.getNode().getElementType();
        if (type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.NAME))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.TEXT))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.STEP_TEXT))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.COMMENT))) {
            return PROSE_TOKENIZER;
        }
        return EMPTY_TOKENIZER;
    }
}
