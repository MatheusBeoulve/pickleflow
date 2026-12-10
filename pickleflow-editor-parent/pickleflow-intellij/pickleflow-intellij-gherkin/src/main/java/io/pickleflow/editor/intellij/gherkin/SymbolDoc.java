package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import io.pickleflow.gherkin.syntax.Hovers;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A tag's attribute, or one of its enum constants, or a variable: what the syntax module's hover says of it, in the
 * one layout, with an attribute leading to its declaration.
 *
 * @param hover the syntax module's hover of it, an {@link Hovers.Kind#ATTRIBUTE} or {@link Hovers.Kind#VARIABLE}
 */
record SymbolDoc(@NotNull Hovers.Hover hover) implements FeatureDocSubject {

    @Override
    public @NotNull TextRange range() {
        return new TextRange(hover.offset(), hover.end());
    }

    @Override
    public @NotNull String title() {
        return hover.title();
    }

    @Override
    public @NotNull Icon icon() {
        return attribute() ? AllIcons.Nodes.Property : AllIcons.Nodes.Variable;
    }

    /** An attribute's declaration; a variable has none in code. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return attribute() ? context.sourceOfReference(hover.offset()) : null;
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        return hover.signature().isEmpty() ? title() : title() + " — " + signature();
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        return FeatureDocBuilder.definition(code(attribute() ? ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE
                        : ExtendedGherkinSyntaxHighlighter.PLACEHOLDER, title()))
                .description(hover.description())
                .section(ExtendedGherkinBundle.message(attribute() ? "doc.section.type" : "doc.section.kind"),
                        hover.signature().isEmpty() ? HtmlChunk.empty() : text(signature()))
                .section(ExtendedGherkinBundle.message("doc.section.declared.by"),
                        attribute() ? context.glueLink(hover.offset()) : HtmlChunk.empty())
                .deprecated(hover.deprecatedReason())
                .location(context.location(hover.offset(), null))
                .html();
    }

    private boolean attribute() {
        return hover.kind() == Hovers.Kind.ATTRIBUTE;
    }

    /** @return the hover's signature as prose: the syntax module marks names in it with backticks, as Markdown */
    private String signature() {
        return hover.signature().replace("`", "");
    }
}
