package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import io.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.grayed;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.link;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.monospace;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.row;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A header: a Feature, Rule, Background, Scenario or Examples, from its keyword to its line's end. Each has its
 * description, then what it holds and runs:
 *
 * <ul>
 *   <li>a Feature or Rule: its scenarios, its Background, its tags and the hooks wrapping it;</li>
 *   <li>a Background: its steps and the scenarios it runs before;</li>
 *   <li>a Scenario: its steps (the Backgrounds' first), how many times an outline runs, its own and inherited tags,
 *       and the hooks wrapping it;</li>
 *   <li>an Examples: how many runs it gives, its columns and its tags.</li>
 * </ul>
 */
final class HeaderDoc implements FeatureDocSubject {

    /** At most this many steps of a Background are listed; the rest are counted. */
    private static final int LISTED_STEPS = 5;

    private final SyntaxNode node;
    private final TextRange range;

    HeaderDoc(@NotNull FeatureDocContext context, @NotNull SyntaxNode node) {
        this.node = node;
        this.range = new TextRange(FeatureDocContext.headerOffset(node), context.headerEnd(node));
    }

    @Override
    public @NotNull TextRange range() {
        return range;
    }

    @Override
    public @NotNull String title() {
        return FeatureDocContext.header(node);
    }

    @Override
    public @NotNull Icon icon() {
        return ExtendedGherkinIcons.of(node.kind());
    }

    /** The header itself: a Feature, Rule, Background, Scenario or Examples is declared where it is written. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return context.sourceAt(range.getStartOffset());
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        Optional<ScenarioTags> tags = node.kind() == NodeKind.SCENARIO
                ? ScenarioTags.at(context.tree(), range.getStartOffset()) : Optional.empty();
        return tags.filter(found -> !found.inherited().isEmpty())
                .map(found -> ExtendedGherkinBundle.message("doc.quick.inherits", title(), found.inheritedText()))
                .orElse(title());
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        FeatureDocBuilder doc = FeatureDocBuilder.definition(FeatureDocContext.headerCode(node))
                .description(FeatureDocContext.description(node));
        switch (node.kind()) {
            case FEATURE, RULE -> doc
                    .section(ExtendedGherkinBundle.message("doc.section.scenarios"), scenarios())
                    .section(ExtendedGherkinBundle.message("doc.section.background"), background(context))
                    .section(ExtendedGherkinBundle.message("doc.section.tags"), ownTags(context))
                    .section(ExtendedGherkinBundle.message("doc.section.wrapped.by"), wrappers(context));
            case BACKGROUND -> doc
                    .section(ExtendedGherkinBundle.message("doc.section.steps"), steps(context, node, Integer.MAX_VALUE))
                    .section(ExtendedGherkinBundle.message("doc.section.runs.before"), runsBefore(context));
            case EXAMPLES -> doc
                    .section(ExtendedGherkinBundle.message("doc.section.runs"), text(ExtendedGherkinBundle.message(
                            "doc.examples.block.runs", rows(node))))
                    .section(ExtendedGherkinBundle.message("doc.section.columns"), columns(context))
                    .section(ExtendedGherkinBundle.message("doc.section.tags"), ownTags(context));
            default -> doc
                    .section(ExtendedGherkinBundle.message("doc.section.steps"), scenarioSteps(context))
                    .section(ExtendedGherkinBundle.message("doc.section.examples"), examples())
                    .section(ExtendedGherkinBundle.message("doc.section.tags"), ownTags(context))
                    .section(ExtendedGherkinBundle.message("doc.section.inherited"), inherited(context))
                    .section(ExtendedGherkinBundle.message("doc.section.wrapped.by"), wrappers(context));
        }
        return doc.location(context.location(range.getStartOffset(), node)).html();
    }

    // ---- Feature and Rule ----

    /** @return how many scenarios it holds, and in how many rules */
    private HtmlChunk scenarios() {
        int scenarios = descendants(node, NodeKind.SCENARIO).size();
        int rules = descendants(node, NodeKind.RULE).size();
        String count = ExtendedGherkinBundle.message("doc.scenarios.count", scenarios);
        return text(rules == 0 ? count : ExtendedGherkinBundle.message("doc.scenarios.in.rules", count, rules));
    }

    /** @return its Background's steps, leading to the Background's documentation; empty when it has none */
    private HtmlChunk background(FeatureDocContext context) {
        SyntaxNode background = node.node(NodeKind.BACKGROUND);
        if (background == null) {
            return HtmlChunk.empty();
        }
        return FeatureDocBuilder.lines(List.of(
                link(FeatureDocLinks.element(FeatureDocContext.headerOffset(background)),
                        text(FeatureDocContext.header(background))),
                steps(context, background, LISTED_STEPS)));
    }

    // ---- Background ----

    /** @return how many scenarios the Background runs before: every one of its Feature or Rule */
    private HtmlChunk runsBefore(FeatureDocContext context) {
        List<SyntaxNode> containers = context.containers(range.getStartOffset());
        SyntaxNode owner = containers.size() > 1 ? containers.get(containers.size() - 2) : null;
        int scenarios = owner == null ? 0 : descendants(owner, NodeKind.SCENARIO).size();
        return text(ExtendedGherkinBundle.message("doc.scenarios.count", scenarios));
    }

    // ---- Scenario ----

    /** @return how many steps the scenario has, after those of the Backgrounds that run before it, which it lists */
    private HtmlChunk scenarioSteps(FeatureDocContext context) {
        String own = ExtendedGherkinBundle.message("doc.steps.count", node.nodes(NodeKind.STEP).size());
        List<SyntaxNode> background = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        for (SyntaxNode container : context.containers(range.getStartOffset())) {
            if (container == node) {
                continue;
            }
            for (SyntaxNode block : container.nodes(NodeKind.BACKGROUND)) {
                List<SyntaxNode> steps = block.nodes(NodeKind.STEP);
                if (!steps.isEmpty()) {
                    sources.add(FeatureDocContext.keyword(container));
                    background.addAll(steps);
                }
            }
        }
        if (background.isEmpty()) {
            return text(own);
        }
        List<HtmlChunk> lines = new ArrayList<>();
        lines.add(text(ExtendedGherkinBundle.message("doc.steps.after.background", own, background.size(),
                joined(sources))));
        lines.add(stepLines(context, background, LISTED_STEPS));
        return FeatureDocBuilder.lines(lines);
    }

    /** @return how many times an outline runs: once per row of each of its Examples; empty when it is no outline */
    private HtmlChunk examples() {
        List<SyntaxNode> blocks = node.nodes(NodeKind.EXAMPLES);
        if (blocks.isEmpty()) {
            return HtmlChunk.empty();
        }
        int total = 0;
        List<HtmlChunk> parts = new ArrayList<>();
        for (SyntaxNode block : blocks) {
            int rows = rows(block);
            total += rows;
            String name = FeatureDocContext.name(block);
            String label = name.isEmpty() ? FeatureDocContext.keyword(block)
                    : FeatureDocContext.keyword(block) + " '" + name + "'";
            parts.add(row(text(rows + " " + ExtendedGherkinBundle.message("doc.examples.from") + " "),
                    link(FeatureDocLinks.element(FeatureDocContext.headerOffset(block)), text(label))));
        }
        HtmlChunk runs = text(ExtendedGherkinBundle.message("doc.examples.runs", total));
        return blocks.size() == 1 ? runs : row(runs, text(": "), FeatureDocBuilder.joined(", ", parts));
    }

    /** @return the tags the scenario inherits, each leading to its type, and from where, leading to that header */
    private HtmlChunk inherited(FeatureDocContext context) {
        Optional<ScenarioTags> tags = ScenarioTags.at(context.tree(), range.getStartOffset());
        if (tags.isEmpty()) {
            return HtmlChunk.empty();
        }
        List<HtmlChunk> lines = new ArrayList<>();
        for (ScenarioTags.Inherited tag : tags.get().inherited()) {
            SyntaxNode source = tag.declaration() < 0 ? null : innermost(context, tag.declaration());
            HtmlChunk from = source == null ? text(tag.from())
                    : link(FeatureDocLinks.element(FeatureDocContext.headerOffset(source)), text(tag.from()));
            List<HtmlChunk> line = new ArrayList<>();
            line.add(context.tagChunk(tag.tag(), tag.declaration()));
            line.add(text(" " + ExtendedGherkinBundle.message("doc.tag.from.prefix") + " "));
            line.add(from);
            appendTagDetails(context, tag.tag(), line);
            lines.add(row(line.toArray(HtmlChunk[]::new)));
        }
        return FeatureDocBuilder.lines(lines);
    }

    // ---- Examples ----

    /** @return the Examples' columns, each leading to its documentation */
    private HtmlChunk columns(FeatureDocContext context) {
        Optional<SyntaxNode> outline = ScenarioOutlines.at(context.tree(), node.offset());
        if (outline.isEmpty()) {
            return HtmlChunk.empty();
        }
        List<HtmlChunk> columns = new ArrayList<>();
        for (ScenarioOutlines.Column column : ScenarioOutlines.columns(context.tree(), outline.get())) {
            if (column.offset() >= node.offset() && column.end() <= node.end()) {
                columns.add(link(FeatureDocLinks.element(column.offset()),
                        code(ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER, "<" + column.name() + ">")));
            }
        }
        return FeatureDocBuilder.joined(", ", columns);
    }

    // ---- shared ----

    /** @return its own tags, one per line, each leading to its type, with the first sentence of what that type does */
    private HtmlChunk ownTags(FeatureDocContext context) {
        List<HtmlChunk> lines = new ArrayList<>();
        for (SyntaxToken tag : FeatureDocContext.tags(node)) {
            List<HtmlChunk> line = new ArrayList<>();
            line.add(context.tagLink(tag));
            appendTagDetails(context, tag.text(), line);
            lines.add(row(line.toArray(HtmlChunk[]::new)));
        }
        return FeatureDocBuilder.lines(lines);
    }

    private static void appendTagDetails(FeatureDocContext context, String tagText, List<HtmlChunk> line) {
        Optional<TagType> type = context.language().tagType(tagText);
        if (type.isPresent()) {
            String summary = firstSentence(type.get().description());
            if (!summary.isEmpty()) {
                line.add(text(" — " + summary));
            }
            if (type.get().deprecated()) {
                String reason = type.get().deprecatedReason();
                line.add(grayed(reason.isEmpty()
                        ? " " + ExtendedGherkinBundle.message("doc.deprecated")
                        : " " + ExtendedGherkinBundle.message("doc.deprecated") + ": " + reason));
            }
        }
    }

    /**
     * @return what wraps each run of it, outermost first, each leading to its documentation: its configurers, which
     *         a run applies before its hooks, then its hooks
     */
    private HtmlChunk wrappers(FeatureDocContext context) {
        List<HtmlChunk> lines = new ArrayList<>();
        for (GherkinConfigurer configurer : context.analysis().hooks().configuring(node)) {
            HtmlChunk label = monospace(configurer.label());
            PsiElement target = context.analysis().glue().configurerResolver().apply(configurer.id());
            lines.add(target != null && target.isValid()
                    ? link(FeatureDocLinks.configurer(configurer.id()), label)
                    : label);
        }
        for (GherkinHook hook : context.analysis().hooks().wrapping(node)) {
            HtmlChunk label = monospace(hook.label());
            PsiElement target = context.analysis().glue().hookResolver().apply(hook.id());
            lines.add(target != null && target.isValid()
                    ? link(FeatureDocLinks.hook(hook.id()), label)
                    : label);
        }
        return FeatureDocBuilder.lines(lines);
    }

    /** @return the steps of {@code block}, at most {@code listed} of them, then how many more there are */
    private static HtmlChunk steps(FeatureDocContext context, SyntaxNode block, int listed) {
        return stepLines(context, block.nodes(NodeKind.STEP), listed);
    }

    private static HtmlChunk stepLines(FeatureDocContext context, List<SyntaxNode> steps, int listed) {
        List<HtmlChunk> lines = new ArrayList<>();
        for (SyntaxNode step : steps.subList(0, Math.min(listed, steps.size()))) {
            lines.add(link(FeatureDocLinks.element(step.offset()), context.stepCode(step)));
        }
        if (steps.size() > listed) {
            lines.add(grayed(ExtendedGherkinBundle.message("doc.more", steps.size() - listed)));
        }
        return FeatureDocBuilder.lines(lines);
    }

    /** @return how many rows an Examples has, its header aside */
    private static int rows(SyntaxNode examples) {
        SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
        return table == null ? 0 : Math.max(0, table.nodes(NodeKind.ROW).size() - 1);
    }

    /** @return the nodes of {@code kind} anywhere under {@code node} */
    private static List<SyntaxNode> descendants(SyntaxNode node, NodeKind kind) {
        List<SyntaxNode> found = new ArrayList<>();
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == kind) {
                found.add(child);
            }
            found.addAll(descendants(child, kind));
        }
        return found;
    }

    /** @return the Feature or Rule declaring what is at {@code offset}, such as a tag it gives its scenarios */
    private static @Nullable SyntaxNode innermost(FeatureDocContext context, int offset) {
        List<SyntaxNode> containers = context.containers(offset);
        return containers.isEmpty() ? null : containers.get(containers.size() - 1);
    }

    /** Such as {@code Feature and the Rule}. */
    private static String joined(List<String> sources) {
        Set<String> distinct = new LinkedHashSet<>(sources);
        List<String> list = new ArrayList<>(distinct);
        String joined = list.get(0);
        for (int i = 1; i < list.size(); i++) {
            joined = ExtendedGherkinBundle.message("doc.steps.background.sources", joined, list.get(i));
        }
        return joined;
    }

    /** The first sentence of a description, or its first paragraph when it has no sentence end there. */
    static String firstSentence(String description) {
        String text = description.strip();
        Matcher blank = FeatureDocBuilder.PARAGRAPHS.matcher(text);
        text = (blank.find() ? text.substring(0, blank.start()) : text).replaceAll("\\s*\\n\\s*", " ");
        for (int i = 0; i < text.length() - 1; i++) {
            if (text.charAt(i) == '.' && Character.isWhitespace(text.charAt(i + 1))) {
                return text.substring(0, i + 1);
            }
        }
        return text;
    }
}
