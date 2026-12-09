package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.options.colors.AttributesDescriptor;
import com.intellij.openapi.options.colors.ColorDescriptor;
import com.intellij.openapi.options.colors.ColorSettingsPage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.PropertyKey;

import javax.swing.Icon;
import java.util.Map;

/**
 * Exposes customizable Extended Gherkin colors under Settings &gt; Editor &gt; Color Scheme.
 */
public final class ExtendedGherkinColorSettingsPage implements ColorSettingsPage {

    private static final Map<String, TextAttributesKey> ADDITIONAL_HIGHLIGHTING = Map.of(
            "param", ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER,
            "placeholder", ExtendedGherkinSyntaxHighlighter.PLACEHOLDER,
            "expr", ExtendedGherkinSyntaxHighlighter.EXPRESSION,
            "arg", ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT,
            "attr", ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE);

    @Override
    public @Nullable Icon getIcon() {
        return ExtendedGherkinFileType.INSTANCE.getIcon();
    }

    @Override
    public @NotNull SyntaxHighlighter getHighlighter() {
        return new ExtendedGherkinSyntaxHighlighter();
    }

    @Override
    public @NotNull String getDemoText() {
        return """
                # extended: true
                # comment
                @Smoke @Retry(<attr>max</attr> = 3, <attr>mode</attr> = FAST)
                Feature: Checkout
                  Supports Extended Gherkin tags, tables, and expressions.

                  Scenario Outline: Buy <param><sku></param>
                    Given env <placeholder>${env}</placeholder> and count <expr>#{1 + 2}</expr>
                    When customer buys <arg>SKU-42</arg>
                      \"\"\"json
                      {"sku": "SKU-42"}
                      \"\"\"
                    Then receipt shows <param><sku></param>:
                      | sku    |
                      | SKU-42 |

                    Examples:
                      | sku    |
                      | SKU-42 |
                """;
    }

    @Override
    public @Nullable Map<String, TextAttributesKey> getAdditionalHighlightingTagToDescriptorMap() {
        return ADDITIONAL_HIGHLIGHTING;
    }

    @Override
    public AttributesDescriptor @NotNull [] getAttributeDescriptors() {
        return new AttributesDescriptor[]{
                descriptor("color.keyword", ExtendedGherkinSyntaxHighlighter.KEYWORD),
                descriptor("color.name", ExtendedGherkinSyntaxHighlighter.NAME),
                descriptor("color.description", ExtendedGherkinSyntaxHighlighter.DESCRIPTION),
                descriptor("color.tag", ExtendedGherkinSyntaxHighlighter.TAG),
                descriptor("color.tag.attribute", ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE),
                descriptor("color.tag.string", ExtendedGherkinSyntaxHighlighter.STRING),
                descriptor("color.tag.number", ExtendedGherkinSyntaxHighlighter.NUMBER),
                descriptor("color.tag.word", ExtendedGherkinSyntaxHighlighter.WORD),
                descriptor("color.comment", ExtendedGherkinSyntaxHighlighter.COMMENT),
                descriptor("color.directive", ExtendedGherkinSyntaxHighlighter.DIRECTIVE),
                descriptor("color.punctuation", ExtendedGherkinSyntaxHighlighter.PUNCTUATION),
                descriptor("color.cell", ExtendedGherkinSyntaxHighlighter.CELL),
                descriptor("color.docstring.fence", ExtendedGherkinSyntaxHighlighter.DOCSTRING_FENCE),
                descriptor("color.docstring.content.type", ExtendedGherkinSyntaxHighlighter.DOCSTRING_CONTENT_TYPE),
                descriptor("color.docstring.body", ExtendedGherkinSyntaxHighlighter.DOCSTRING_TEXT),
                descriptor("color.outline.parameter", ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER),
                descriptor("color.placeholder", ExtendedGherkinSyntaxHighlighter.PLACEHOLDER),
                descriptor("color.expression", ExtendedGherkinSyntaxHighlighter.EXPRESSION),
                descriptor("color.step.argument", ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT)
        };
    }

    private static AttributesDescriptor descriptor(@PropertyKey(resourceBundle = ExtendedGherkinBundle.PATH) String key,
                                                   TextAttributesKey attributes) {
        return new AttributesDescriptor(ExtendedGherkinBundle.message(key), attributes);
    }

    @Override
    public ColorDescriptor @NotNull [] getColorDescriptors() {
        return ColorDescriptor.EMPTY_ARRAY;
    }

    @Override
    public @NotNull String getDisplayName() {
        return ExtendedGherkinLanguage.INSTANCE.getDisplayName();
    }
}
