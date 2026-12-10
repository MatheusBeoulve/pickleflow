package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.openapi.util.text.StringUtil;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The documentation of a scenario's header, in the platform's documentation layout: the scenario and where it is (its
 * Feature and any Rule), its description, the steps it runs (the Backgrounds' first), how many times an outline runs,
 * and its tags (its own and those it inherits, each with what its {@code @Meta} type says it does).
 */
final class ScenarioDocumentation {

    /** At most this many Background steps are listed; the rest are counted. */
    private static final int LISTED_BACKGROUND_STEPS = 5;

    private ScenarioDocumentation() {}

    /**
     * @param analysis the analysis of the scenario's file: its language, whose tag types describe the tags, its tree,
     *                 and the hooks wrapping its nodes
     * @param tags     the scenario's tags, in that tree
     * @return its documentation, as HTML
     */
    static @NotNull @Nls String html(@NotNull ExtendedGherkinLanguageService.ResolvedAnalysis analysis,
                                     @NotNull ScenarioTags tags) {
        GherkinLanguage language = analysis.language();
        SyntaxTree tree = analysis.tree();
        SyntaxNode scenario = tags.scenario();
        List<SyntaxNode> path = enclosing(tree, scenario);

        StringBuilder html = new StringBuilder(DocumentationMarkup.DEFINITION_START)
                .append("<b>").append(escape(keyword(scenario))).append(":</b>");
        String name = name(scenario);
        if (!name.isEmpty()) {
            html.append(' ').append(escape(name));
        }
        String location = location(path);
        if (!location.isEmpty()) {
            html.append("<br/>").append(DocumentationMarkup.GRAYED_START).append(escape(location))
                    .append(DocumentationMarkup.GRAYED_END);
        }
        html.append(DocumentationMarkup.DEFINITION_END);

        List<String> description = description(scenario);
        if (!description.isEmpty()) {
            html.append(DocumentationMarkup.CONTENT_START)
                    .append(escape(String.join("\n", description)).replace("\n", "<br/>"))
                    .append(DocumentationMarkup.CONTENT_END);
        }

        html.append(DocumentationMarkup.SECTIONS_START);
        steps(html, scenario, path);
        examples(html, scenario);
        if (!tags.own().isEmpty()) {
            List<String> lines = new ArrayList<>();
            for (String tag : tags.own()) {
                lines.add(tag(language, tag, ""));
            }
            section(html, ExtendedGherkinBundle.message("doc.tags"), String.join("<br/>", lines));
        }
        if (!tags.inherited().isEmpty()) {
            List<String> lines = new ArrayList<>();
            for (ScenarioTags.Inherited tag : tags.inherited()) {
                lines.add(tag(language, tag.tag(), tag.from()));
            }
            section(html, ExtendedGherkinBundle.message("doc.inherited"), String.join("<br/>", lines));
        }
        List<GherkinHook> hooks = analysis.hooks().wrapping(scenario);
        if (!hooks.isEmpty()) {
            section(html, ExtendedGherkinBundle.message("doc.hooks"),
                    String.join("<br/>", hooks.stream().map(hook -> escape(hook.label())).toList()));
        }
        return html.append(DocumentationMarkup.SECTIONS_END).toString();
    }

    /** The scenario's steps, after those of the Backgrounds that run before it. */
    private static void steps(StringBuilder html, SyntaxNode scenario, List<SyntaxNode> path) {
        int own = scenario.nodes(NodeKind.STEP).size();
        List<String> background = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        for (SyntaxNode container : path) {
            for (SyntaxNode block : container.nodes(NodeKind.BACKGROUND)) {
                List<SyntaxNode> steps = block.nodes(NodeKind.STEP);
                if (steps.isEmpty()) {
                    continue;
                }
                sources.add(kindName(container));
                for (SyntaxNode step : steps) {
                    background.add(stepText(step));
                }
            }
        }
        String content = ExtendedGherkinBundle.message("doc.steps.count", own);
        if (!background.isEmpty()) {
            StringBuilder listed = new StringBuilder(ExtendedGherkinBundle.message("doc.steps.after.background",
                    content, background.size(),
                    joined(sources)));
            for (int i = 0; i < Math.min(background.size(), LISTED_BACKGROUND_STEPS); i++) {
                listed.append("<br/><code>").append(escape(background.get(i))).append("</code>");
            }
            if (background.size() > LISTED_BACKGROUND_STEPS) {
                listed.append("<br/>").append(DocumentationMarkup.GRAYED_START)
                        .append(ExtendedGherkinBundle.message("doc.steps.more",
                                background.size() - LISTED_BACKGROUND_STEPS))
                        .append(DocumentationMarkup.GRAYED_END);
            }
            section(html, ExtendedGherkinBundle.message("doc.steps"), listed.toString());
        } else {
            section(html, ExtendedGherkinBundle.message("doc.steps"), content);
        }
    }

    /** How many times an outline runs: once per row of each of its Examples tables. */
    private static void examples(StringBuilder html, SyntaxNode scenario) {
        List<SyntaxNode> blocks = scenario.nodes(NodeKind.EXAMPLES);
        if (blocks.isEmpty()) {
            return;
        }
        int total = 0;
        List<String> parts = new ArrayList<>();
        for (SyntaxNode block : blocks) {
            SyntaxNode table = block.node(NodeKind.DATA_TABLE);
            int rows = table == null ? 0 : Math.max(0, table.nodes(NodeKind.ROW).size() - 1);
            total += rows;
            String name = name(block);
            parts.add(ExtendedGherkinBundle.message("doc.examples.part", rows,
                    name.isEmpty() ? keyword(block) : keyword(block) + " '" + name + "'"));
        }
        StringBuilder content = new StringBuilder(ExtendedGherkinBundle.message("doc.examples.runs", total));
        if (blocks.size() > 1) {
            content.append(": ").append(escape(String.join(", ", parts)));
        }
        section(html, ExtendedGherkinBundle.message("doc.examples"), content.toString());
    }

    /** One tag: its name, where it is declared when not on the scenario, and the first sentence of its type's description. */
    private static String tag(GherkinLanguage language, String tag, String from) {
        StringBuilder line = new StringBuilder("<code>").append(escape(tag)).append("</code>");
        if (!from.isEmpty()) {
            line.append(' ').append(DocumentationMarkup.GRAYED_START)
                    .append(escape(ExtendedGherkinBundle.message("doc.tag.from", from)))
                    .append(DocumentationMarkup.GRAYED_END);
        }
        Optional<TagType> type = language.tagType(tag);
        if (type.isPresent()) {
            String summary = firstSentence(type.get().description());
            if (!summary.isEmpty()) {
                line.append(" — ").append(escape(summary));
            }
            if (type.get().deprecated()) {
                line.append(" <b>").append(ExtendedGherkinBundle.message("doc.deprecated")).append("</b> ")
                        .append(escape(type.get().deprecatedReason()));
            }
        }
        return line.toString();
    }

    /** The Feature and any Rule the scenario is in, outermost first. */
    private static List<SyntaxNode> enclosing(SyntaxTree tree, SyntaxNode scenario) {
        List<SyntaxNode> path = new ArrayList<>();
        for (SyntaxNode node : tree.nodesAt(scenario.offset())) {
            if (node.kind() == NodeKind.FEATURE || node.kind() == NodeKind.RULE) {
                path.add(node);
            }
        }
        return path;
    }

    /** Such as {@code Feature 'Store' › Rule 'Cart'}. */
    private static String location(List<SyntaxNode> path) {
        List<String> parts = new ArrayList<>();
        for (SyntaxNode node : path) {
            String name = name(node);
            parts.add(name.isEmpty() ? keyword(node) : keyword(node) + " '" + name + "'");
        }
        return String.join(" › ", parts);
    }

    /** The description's lines, without their indentation or the comments among them. */
    private static List<String> description(SyntaxNode scenario) {
        SyntaxNode description = scenario.node(NodeKind.DESCRIPTION);
        List<String> lines = new ArrayList<>();
        if (description == null) {
            return lines;
        }
        for (SyntaxToken token : description.tokens()) {
            if (token.kind() == TokenKind.TEXT && !token.text().isBlank()) {
                lines.add(token.text().strip());
            }
        }
        return lines;
    }

    private static String stepText(SyntaxNode step) {
        SyntaxToken keyword = step.keyword();
        SyntaxToken text = step.token(TokenKind.STEP_TEXT);
        String head = keyword == null ? "" : keyword.text().strip();
        String body = text == null ? "" : text.text().strip();
        return head.isEmpty() ? body : head + " " + body;
    }

    private static String keyword(SyntaxNode node) {
        @Nullable SyntaxToken keyword = node.keyword();
        return keyword == null ? kindName(node) : keyword.text().strip();
    }

    private static String kindName(SyntaxNode node) {
        return switch (node.kind()) {
            case RULE -> "Rule";
            case FEATURE -> "Feature";
            case EXAMPLES -> "Examples";
            default -> "Scenario";
        };
    }

    private static String name(SyntaxNode node) {
        SyntaxToken name = node.token(TokenKind.NAME);
        return name == null ? "" : name.text().strip();
    }

    /** The first sentence of a description, or its first line when it has no sentence end there. */
    static String firstSentence(String description) {
        String text = description.strip();
        int newline = text.indexOf('\n');
        if (newline >= 0) {
            int paragraph = text.indexOf("\n\n");
            text = text.substring(0, paragraph >= 0 ? paragraph : text.length()).replaceAll("\\s*\\n\\s*", " ");
        }
        for (int i = 0; i < text.length() - 1; i++) {
            if (text.charAt(i) == '.' && Character.isWhitespace(text.charAt(i + 1))) {
                return text.substring(0, i + 1);
            }
        }
        return text;
    }

    /** Such as {@code Feature and the Rule}. */
    private static String joined(List<String> sources) {
        String joined = sources.get(0);
        for (int i = 1; i < sources.size(); i++) {
            joined = ExtendedGherkinBundle.message("doc.steps.background.sources", joined, sources.get(i));
        }
        return joined;
    }

    private static void section(StringBuilder html, String header, String content) {
        html.append(DocumentationMarkup.SECTION_HEADER_START).append(header)
                .append(DocumentationMarkup.SECTION_SEPARATOR).append(content)
                .append(DocumentationMarkup.SECTION_END);
    }

    private static String escape(String text) {
        return StringUtil.escapeXmlEntities(text);
    }
}
