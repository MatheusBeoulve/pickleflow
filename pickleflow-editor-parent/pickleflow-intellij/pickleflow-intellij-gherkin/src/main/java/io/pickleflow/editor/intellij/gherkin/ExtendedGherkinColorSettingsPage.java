package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.options.colors.AttributesDescriptor;
import com.intellij.openapi.options.colors.ColorDescriptor;
import com.intellij.openapi.options.colors.ColorSettingsPage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.Map;

/**
 * Exposes customizable Extended Gherkin colors under Settings &gt; Editor &gt; Color Scheme.
 */
public final class ExtendedGherkinColorSettingsPage implements ColorSettingsPage {

    private static final AttributesDescriptor[] DESCRIPTORS = new AttributesDescriptor[]{
            new AttributesDescriptor("Keyword", ExtendedGherkinSyntaxHighlighter.KEYWORD),
            new AttributesDescriptor("Element name", ExtendedGherkinSyntaxHighlighter.NAME),
            new AttributesDescriptor("Description", ExtendedGherkinSyntaxHighlighter.DESCRIPTION),
            new AttributesDescriptor("Tag", ExtendedGherkinSyntaxHighlighter.TAG),
            new AttributesDescriptor("Tag attribute", ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE),
            new AttributesDescriptor("Tag string", ExtendedGherkinSyntaxHighlighter.STRING),
            new AttributesDescriptor("Tag number", ExtendedGherkinSyntaxHighlighter.NUMBER),
            new AttributesDescriptor("Tag constant / word", ExtendedGherkinSyntaxHighlighter.WORD),
            new AttributesDescriptor("Comment", ExtendedGherkinSyntaxHighlighter.COMMENT),
            new AttributesDescriptor("Directive (# language / # extended)", ExtendedGherkinSyntaxHighlighter.DIRECTIVE),
            new AttributesDescriptor("Punctuation & pipes", ExtendedGherkinSyntaxHighlighter.PUNCTUATION),
            new AttributesDescriptor("Table cell", ExtendedGherkinSyntaxHighlighter.CELL),
            new AttributesDescriptor("DocString fence", ExtendedGherkinSyntaxHighlighter.DOCSTRING_FENCE),
            new AttributesDescriptor("DocString content type", ExtendedGherkinSyntaxHighlighter.DOCSTRING_CONTENT_TYPE),
            new AttributesDescriptor("DocString body", ExtendedGherkinSyntaxHighlighter.DOCSTRING_TEXT),
            new AttributesDescriptor("Outline parameter (<column>)", ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER),
            new AttributesDescriptor("Placeholder (${...})", ExtendedGherkinSyntaxHighlighter.PLACEHOLDER),
            new AttributesDescriptor("Expression (#{...})", ExtendedGherkinSyntaxHighlighter.EXPRESSION),
            new AttributesDescriptor("Matched step argument", ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT)
    };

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
        return DESCRIPTORS;
    }

    @Override
    public ColorDescriptor @NotNull [] getColorDescriptors() {
        return ColorDescriptor.EMPTY_ARRAY;
    }

    @Override
    public @NotNull String getDisplayName() {
        return "Extended Gherkin";
    }
}
