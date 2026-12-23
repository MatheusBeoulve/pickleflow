package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.lang.documentation.DocumentationSettings;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.richcopy.HtmlSyntaxInfoUtil;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import org.jetbrains.annotations.Nls;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one layout every hover of a feature file has, the platform's documentation layout as Java's has it:
 *
 * <ol>
 *   <li>a definition: what is documented, written as code in the editor's colors;</li>
 *   <li>its description;</li>
 *   <li>sections: a label and its content per row, such as the definition a step matches;</li>
 *   <li>a location line at the bottom: the Feature, Rule and Scenario it is in, each a link.</li>
 * </ol>
 *
 * <p>The chunk helpers build the pieces: {@link #code} colors text as the editor does, {@link #link} leads to another
 * element's documentation. Every text given is escaped here, so a subject passes plain text.</p>
 */
@SuppressWarnings("UnstableApiUsage") // DocumentationSettings is experimental and is the only platform doc API
final class FeatureDocBuilder {

    /** What separates paragraphs: a blank line. */
    static final Pattern PARAGRAPHS = Pattern.compile("\\n\\s*\\n");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]+)`");

    private final HtmlChunk definition;
    private final List<HtmlChunk> content = new ArrayList<>();
    private final List<HtmlChunk> sections = new ArrayList<>();
    private HtmlChunk location = HtmlChunk.empty();

    private FeatureDocBuilder(HtmlChunk definition) {
        this.definition = definition;
    }

    /** @param definition what is documented, as code: built from {@link #code} and {@link #text} chunks */
    static FeatureDocBuilder definition(HtmlChunk definition) {
        return new FeatureDocBuilder(definition);
    }

    /** Adds a description, plain text whose blank lines separate paragraphs; nothing when it is blank. */
    FeatureDocBuilder description(String text) {
        for (String paragraph : PARAGRAPHS.split(text.strip(), -1)) {
            if (!paragraph.isBlank()) {
                content.add(HtmlChunk.p().addText(paragraph.strip().replaceAll("\\s*\\n\\s*", " ")));
            }
        }
        return this;
    }

    /** Adds a description whose inline {@code `...`} spans render as {@code <code>}; nothing when blank. */
    FeatureDocBuilder proseDescription(String text) {
        for (String paragraph : PARAGRAPHS.split(text.strip(), -1)) {
            if (!paragraph.isBlank()) {
                content.add(HtmlChunk.p().child(prose(paragraph.strip().replaceAll("\\s*\\n\\s*", " "))));
            }
        }
        return this;
    }

    /** Adds a paragraph that warns, such as why a step's definition cannot be used here. */
    FeatureDocBuilder warning(@Nls String text) {
        content.add(HtmlChunk.p().child(HtmlChunk.tag("b").addText(text)));
        return this;
    }

    /** Adds a row of the sections; nothing when {@code value} is empty. */
    FeatureDocBuilder section(@Nls String label, HtmlChunk value) {
        if (!value.isEmpty()) {
            sections.add(HtmlChunk.tag("tr").children(
                    DocumentationMarkup.SECTION_HEADER_CELL.child(HtmlChunk.text(label + ":")),
                    DocumentationMarkup.SECTION_CONTENT_CELL.child(value)));
        }
        return this;
    }

    /** Adds the Deprecated row, as every deprecated element's documentation has it; nothing when not deprecated. */
    FeatureDocBuilder deprecated(String reason) {
        return reason.isEmpty() ? this
                : section(ExtendedGherkinBundle.message("doc.deprecated"), HtmlChunk.text(reason));
    }

    /** Sets the location line, such as the Feature and Rule a step is in. */
    FeatureDocBuilder location(HtmlChunk location) {
        this.location = location;
        return this;
    }

    /** @return the documentation, as HTML */
    @Nls String html() {
        List<HtmlChunk> parts = new ArrayList<>();
        parts.add(DocumentationMarkup.DEFINITION_ELEMENT.child(DocumentationMarkup.PRE_ELEMENT.child(definition)));
        if (!content.isEmpty()) {
            parts.add(DocumentationMarkup.CONTENT_ELEMENT.children(content));
        }
        if (!sections.isEmpty()) {
            parts.add(DocumentationMarkup.SECTIONS_TABLE.children(sections));
        }
        if (!location.isEmpty()) {
            parts.add(DocumentationMarkup.BOTTOM_ELEMENT.child(location));
        }
        return HtmlChunk.fragment(parts.toArray(HtmlChunk[]::new)).toString();
    }

    // ---- chunks ----

    /** @return {@code text} colored as the editor colors {@code key}, such as a keyword or a tag */
    static HtmlChunk code(TextAttributesKey key, String text) {
        // the platform's styled span takes HTML, so the text is escaped first
        return HtmlChunk.raw(HtmlSyntaxInfoUtil.appendStyledSpan(new StringBuilder(), key,
                StringUtil.escapeXmlEntities(text), DocumentationSettings.getHighlightingSaturation(false)).toString());
    }

    /** @return {@code text}, escaped */
    static HtmlChunk text(String text) {
        return HtmlChunk.text(text);
    }

    /** @return {@code text} as code, in the editor's font but not colored */
    static HtmlChunk monospace(String text) {
        return HtmlChunk.tag("code").addText(text);
    }

    /** @return {@code text} with paired {@code `...`} spans rendered as {@code <code>} */
    static HtmlChunk prose(String text) {
        Matcher code = INLINE_CODE.matcher(text);
        if (!code.find()) {
            return HtmlChunk.text(text);
        }
        List<HtmlChunk> parts = new ArrayList<>();
        int at = 0;
        do {
            if (code.start() > at) {
                parts.add(HtmlChunk.text(text.substring(at, code.start())));
            }
            parts.add(monospace(code.group(1)));
            at = code.end();
        } while (code.find());
        if (at < text.length()) {
            parts.add(HtmlChunk.text(text.substring(at)));
        }
        return HtmlChunk.fragment(parts.toArray(HtmlChunk[]::new));
    }

    /** @return {@code text} grayed, as the platform grays where an element is */
    static HtmlChunk grayed(String text) {
        return DocumentationMarkup.GRAYED_ELEMENT.addText(text);
    }

    /** @return {@code label} leading to the documentation {@code href} names, made by {@link FeatureDocLinks} */
    static HtmlChunk link(String href, HtmlChunk label) {
        return HtmlChunk.link(href, label);
    }

    /** @return {@code chunks} side by side */
    static HtmlChunk row(HtmlChunk... chunks) {
        return HtmlChunk.fragment(chunks);
    }

    /** @return {@code lines} one under another; empty when there is none */
    static HtmlChunk lines(List<HtmlChunk> lines) {
        List<HtmlChunk> parts = new ArrayList<>();
        for (HtmlChunk line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            if (!parts.isEmpty()) {
                parts.add(HtmlChunk.br());
            }
            parts.add(line);
        }
        return HtmlChunk.fragment(parts.toArray(HtmlChunk[]::new));
    }

    /** @return {@code parts} joined by {@code separator} */
    static HtmlChunk joined(String separator, List<HtmlChunk> parts) {
        List<HtmlChunk> joined = new ArrayList<>();
        for (HtmlChunk part : parts) {
            if (!joined.isEmpty()) {
                joined.add(HtmlChunk.text(separator));
            }
            joined.add(part);
        }
        return HtmlChunk.fragment(joined.toArray(HtmlChunk[]::new));
    }
}
