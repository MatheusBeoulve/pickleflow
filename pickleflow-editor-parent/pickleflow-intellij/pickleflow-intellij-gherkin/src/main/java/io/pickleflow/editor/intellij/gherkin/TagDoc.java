package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.pom.Navigatable;
import io.pickleflow.gherkin.model.tag.AttributeType;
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
import java.util.Map;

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
        String tail = ": " + attribute.type().written();
        if (attribute.defaultValue() != null) {
            tail += " = " + formatDefault(attribute.type(), attribute.defaultValue());
        }
        return row(code(ExtendedGherkinSyntaxHighlighter.TAG_ATTRIBUTE, attribute.name()),
                monospace(tail),
                attribute.required() ? grayed(" " + ExtendedGherkinBundle.message("doc.attribute.required"))
                        : HtmlChunk.empty());
    }

    private static String formatDefault(AttributeType type, Object value) {
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof String constant) {
            return constant;
        }
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof List<?> list) {
            List<String> constants = new ArrayList<>(list.size());
            for (Object item : list) {
                constants.add(String.valueOf(item));
            }
            return "[" + String.join(", ", constants) + "]";
        }
        return formatValue(value);
    }

    private static String formatValue(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String str) {
            return "\"" + str.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        if (value instanceof Character ch) {
            return "'" + ch + "'";
        }
        if (value instanceof List<?> list) {
            List<String> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(formatValue(item));
            }
            return "[" + String.join(", ", items) + "]";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> entries = new ArrayList<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                entries.add(entry.getKey() + " = " + formatValue(entry.getValue()));
            }
            return "{" + String.join(", ", entries) + "}";
        }
        return String.valueOf(value);
    }
}
