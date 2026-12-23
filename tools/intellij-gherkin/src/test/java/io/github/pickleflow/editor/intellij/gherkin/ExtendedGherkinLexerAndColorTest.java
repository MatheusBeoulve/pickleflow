package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.psi.tree.IElementType;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExtendedGherkinLexerAndColorTest {

    @Test
    void lexesLosslesslyIncludingExtendedTagsAndCaseInsensitiveKeywords() {
        String source = """
                # extended: true
                @Retry(max = 3)
                feature: Checkout
                  scenario outline: Buy <sku>
                    given <sku>
                    examples:
                      | sku   |
                      | SKU-1 |
                """;
        ExtendedGherkinLexerAdapter lexer = new ExtendedGherkinLexerAdapter();
        lexer.start(source, 0, source.length(), 0);
        StringBuilder reconstructed = new StringBuilder();
        List<IElementType> types = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            reconstructed.append(source, lexer.getTokenStart(), lexer.getTokenEnd());
            types.add(lexer.getTokenType());
            lexer.advance();
        }
        assertThat(reconstructed.toString()).isEqualTo(source);
        assertThat(lexer.getTokenType()).isNull();
        assertThat(lexer.getState()).isEqualTo(0);
        assertThat(types).contains(
                ExtendedGherkinTokenTypes.tokenType(TokenKind.DIRECTIVE),
                ExtendedGherkinTokenTypes.tokenType(TokenKind.TAG),
                ExtendedGherkinTokenTypes.tokenType(TokenKind.FEATURE_KEYWORD),
                ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_OUTLINE_KEYWORD),
                ExtendedGherkinTokenTypes.tokenType(TokenKind.GIVEN_KEYWORD),
                ExtendedGherkinTokenTypes.tokenType(TokenKind.EXAMPLES_KEYWORD));
    }

    @Test
    void exposesColorSettingsDescriptorsAndHighlighter() {
        ExtendedGherkinColorSettingsPage page = new ExtendedGherkinColorSettingsPage();
        assertThat(page.getDisplayName()).isEqualTo("Extended Gherkin");
        assertThat(page.getAttributeDescriptors()).isNotEmpty();
        assertThat(page.getDemoText()).contains("# extended: true");
        assertThat(page.getHighlighter().getTokenHighlights(
                ExtendedGherkinTokenTypes.tokenType(TokenKind.GIVEN_KEYWORD)))
                .containsExactly(ExtendedGherkinSyntaxHighlighter.KEYWORD);
    }
}
