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

/**
 * A tag's attribute, or one of its enum constants: what the syntax module's hover says of it, in the one layout,
 * leading to its declaration.
 *
 * @param hover the syntax module's hover of it, an {@link Hovers.Kind#ATTRIBUTE}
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
        return AllIcons.Nodes.Property;
    }

    /** The attribute's declaration. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return context.sourceOfReference(hover.offset());
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        return hover.signature().isEmpty() ? title() : title() + " — " + signature();
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        return FeatureDocBuilder.definition(code(ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE, title()))
                .proseDescription(hover.description())
                .section(ExtendedGherkinBundle.message("doc.section.type"),
                        hover.signature().isEmpty() ? HtmlChunk.empty() : FeatureDocBuilder.prose(hover.signature()))
                .section(ExtendedGherkinBundle.message("doc.section.declared.by"),
                        context.glueLink(hover.offset()))
                .deprecated(hover.deprecatedReason())
                .location(context.location(hover.offset(), null))
                .html();
    }

    /** @return the hover's signature as prose: the syntax module marks names in it with backticks, as Markdown */
    private String signature() {
        return hover.signature().replace("`", "");
    }
}
