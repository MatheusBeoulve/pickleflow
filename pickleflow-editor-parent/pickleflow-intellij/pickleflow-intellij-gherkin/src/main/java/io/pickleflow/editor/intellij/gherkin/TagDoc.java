package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.pom.Navigatable;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Hovers;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.grayed;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.monospace;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.row;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/** A tag: what its {@code @Meta} type says it does, its attributes, where it may go, and a link to that type. */
final class TagDoc implements FeatureDocSubject {

    private final TagType type;
    private final TextRange range;

    private TagDoc(TagType type, TextRange range) {
        this.type = type;
        this.range = range;
    }

    /** @return the tag {@code hover} is on, with its type; {@code null} when it has none */
    static @Nullable TagDoc at(@NotNull FeatureDocContext context, @NotNull Hovers.Hover hover) {
        String written = context.tree().text().substring(hover.offset(), hover.end());
        return context.language().tagType(written)
                .map(type -> new TagDoc(type, new TextRange(hover.offset(), hover.end())))
                .orElse(null);
    }

    @Override
    public @NotNull TextRange range() {
        return range;
    }

    @Override
    public @NotNull String title() {
        return "@" + type.name();
    }

    @Override
    public @NotNull Icon icon() {
        return AllIcons.Nodes.Annotationtype;
    }

    /** The tag's {@code @Meta} type. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return context.sourceOfReference(range.getStartOffset() + 1);
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        String summary = HeaderDoc.firstSentence(type.description());
        return summary.isEmpty() ? title() : title() + " — " + summary;
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        List<HtmlChunk> attributes = new ArrayList<>();
        for (TagAttribute attribute : type.attributes()) {
            attributes.add(attribute(attribute));
        }
        List<HtmlChunk> targets = new ArrayList<>();
        for (MetaTarget target : type.targets()) {
            targets.add(text(StringUtil.capitalize(target.name().toLowerCase(Locale.ROOT))));
        }
        return FeatureDocBuilder.definition(code(ExtendedGherkinSyntaxHighlighter.TAG, title()))
                .description(type.description())
                .section(ExtendedGherkinBundle.message("doc.section.attributes"), FeatureDocBuilder.lines(attributes))
                .section(ExtendedGherkinBundle.message("doc.section.applies.to"), FeatureDocBuilder.joined(", ", targets))
                .section(ExtendedGherkinBundle.message("doc.section.declared.by"),
                        context.glueLink(range.getStartOffset() + 1))
                .deprecated(type.deprecatedReason())
                .location(context.location(range.getStartOffset(), null))
                .html();
    }

    /** @return an attribute as declared: its name and type, then its default, or that it is required */
    private static HtmlChunk attribute(TagAttribute attribute) {
        String declared = attribute.name() + ": " + attribute.type().written();
        if (attribute.defaultValue() != null) {
            declared += " = " + attribute.defaultValue();
        }
        return row(code(ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE, attribute.name()),
                monospace(declared.substring(attribute.name().length())),
                attribute.required() ? grayed(" " + ExtendedGherkinBundle.message("doc.attribute.required"))
                        : HtmlChunk.empty());
    }
}
