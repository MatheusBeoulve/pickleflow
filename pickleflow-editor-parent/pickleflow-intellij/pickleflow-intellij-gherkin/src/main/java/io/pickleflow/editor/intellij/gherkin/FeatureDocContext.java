package io.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.util.EditSourceUtil;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.presentation.java.SymbolPresentationUtil;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.grayed;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.link;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.monospace;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A feature file and its analysis, as its documentation reads them, with what every subject's documentation shows
 * alike: how a header, a tag or a step is written, the links to them, and the location line.
 *
 * @param file     the feature file
 * @param analysis its analysis
 */
record FeatureDocContext(@NotNull PsiFile file, @NotNull ExtendedGherkinLanguageService.ResolvedAnalysis analysis) {

    /** The nodes a documented element can be in, outermost first, and which have a header. */
    private static final Set<NodeKind> CONTAINERS = Set.of(
            NodeKind.FEATURE, NodeKind.RULE, NodeKind.BACKGROUND, NodeKind.SCENARIO, NodeKind.EXAMPLES);

    static @NotNull FeatureDocContext of(@NotNull PsiFile file) {
        return new FeatureDocContext(file, ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file));
    }

    SyntaxTree tree() {
        return analysis.tree();
    }

    GherkinLanguage language() {
        return analysis.language();
    }

    // ---- headers ----

    /** @return the Feature, Rule, Background, Scenario and Examples {@code offset} is in, outermost first */
    List<SyntaxNode> containers(int offset) {
        List<SyntaxNode> containers = new ArrayList<>();
        for (SyntaxNode node : tree().nodesAt(offset)) {
            if (CONTAINERS.contains(node.kind())) {
                containers.add(node);
            }
        }
        return containers;
    }

    /** @return the container whose header line holds {@code offset}, from its keyword to its line's end; or null */
    @Nullable SyntaxNode headerAt(int offset) {
        List<SyntaxNode> containers = containers(offset);
        for (int i = containers.size() - 1; i >= 0; i--) {
            SyntaxNode node = containers.get(i);
            SyntaxToken keyword = node.keyword();
            if (keyword != null && offset >= keyword.offset() && offset <= lineEnd(keyword.offset())) {
                return node;
            }
        }
        return null;
    }

    /** @return where a container's header starts: its keyword */
    static int headerOffset(@NotNull SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        return keyword != null ? keyword.offset() : node.offset();
    }

    /** @return where the header of {@code node} ends: the end of its line */
    int headerEnd(@NotNull SyntaxNode node) {
        return lineEnd(headerOffset(node));
    }

    /** @return the keyword a container is written with, such as {@code Scenario Outline} */
    static @NotNull String keyword(@NotNull SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        if (keyword != null) {
            return keyword.text().strip();
        }
        return switch (node.kind()) {
            case FEATURE -> "Feature";
            case RULE -> "Rule";
            case BACKGROUND -> "Background";
            case EXAMPLES -> "Examples";
            default -> "Scenario";
        };
    }

    /** @return a container's name, or an empty string */
    static @NotNull String name(@NotNull SyntaxNode node) {
        SyntaxToken name = node.token(TokenKind.NAME);
        return name == null ? "" : name.text().strip();
    }

    /** @return a container's header as written, such as {@code Scenario: Pay} */
    static @NotNull String header(@NotNull SyntaxNode node) {
        String name = name(node);
        return name.isEmpty() ? keyword(node) + ":" : keyword(node) + ": " + name;
    }

    /** @return a container's description, its lines joined, without their indentation or comments */
    static @NotNull String description(@NotNull SyntaxNode node) {
        SyntaxNode description = node.node(NodeKind.DESCRIPTION);
        List<String> lines = new ArrayList<>();
        if (description != null) {
            for (SyntaxToken token : description.tokens()) {
                if (token.kind() == TokenKind.TEXT) {
                    lines.add(token.text().strip());
                }
            }
        }
        return String.join("\n", lines);
    }

    /** @return a container's header as code: its keyword colored as the editor colors it, then its name */
    static HtmlChunk headerCode(@NotNull SyntaxNode node) {
        String name = name(node);
        return FeatureDocBuilder.row(code(ExtendedGherkinSyntaxHighlighter.KEYWORD, keyword(node) + ":"),
                name.isEmpty() ? HtmlChunk.empty() : text(" " + name));
    }

    /** @return a container's header, leading to its documentation */
    static HtmlChunk headerLink(@NotNull SyntaxNode node) {
        return link(FeatureDocLinks.element(headerOffset(node)), text(header(node)));
    }

    // ---- glue ----

    /**
     * @return where Ctrl+click at {@code offset} goes in the glue, named as the IDE names a symbol, such as
     *         {@code add(String)} in {@code CartSteps}, and leading to its documentation; empty when it goes nowhere
     */
    HtmlChunk glueLink(int offset) {
        return glueLink(FeatureDocLinks.reference(offset), FeatureDocLinks.resolve(file, offset));
    }

    /**
     * @return {@code target} named as the IDE names a symbol, leading to {@code href}; empty when {@code target} is
     *         absent, invalid, or in a feature file
     */
    HtmlChunk glueLink(@NotNull String href, @Nullable PsiElement target) {
        if (target == null || !target.isValid() || target.getContainingFile() instanceof ExtendedGherkinFile) {
            return HtmlChunk.empty();
        }
        String container = SymbolPresentationUtil.getSymbolContainerText(target);
        return FeatureDocBuilder.row(
                link(href, monospace(SymbolPresentationUtil.getSymbolPresentableText(target))),
                container == null || container.isBlank() ? HtmlChunk.empty() : grayed(" " + container));
    }

    // ---- sources ----

    /** @return the source of {@code target}, or {@code null} when it has none */
    static @Nullable Navigatable sourceOf(@Nullable PsiElement target) {
        return target == null || !target.isValid() ? null : EditSourceUtil.getDescriptor(target);
    }

    /** @return the source of what Ctrl+click at {@code offset} goes to; {@code null} when it goes nowhere */
    @Nullable Navigatable sourceOfReference(int offset) {
        return sourceOf(FeatureDocLinks.resolve(file, offset));
    }

    /** @return {@code offset} of this file, as a source to go to */
    @Nullable Navigatable sourceAt(int offset) {
        VirtualFile virtualFile = file.getVirtualFile();
        return virtualFile == null ? null : new OpenFileDescriptor(file.getProject(), virtualFile, offset);
    }

    // ---- tags and steps ----

    /** @return the tag tokens written on {@code owner}, such as a Scenario's, in order */
    static List<SyntaxToken> tags(@NotNull SyntaxNode owner) {
        List<SyntaxToken> tags = new ArrayList<>();
        for (SyntaxNode block : owner.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                SyntaxToken token = tag.token(TokenKind.TAG);
                if (token != null) {
                    tags.add(token);
                }
            }
        }
        return tags;
    }

    /** @return a tag as code, leading to its {@code @Meta} type or tag documentation when known */
    HtmlChunk tagLink(@NotNull SyntaxToken tag) {
        return tagChunk(tag.text(), tag.offset());
    }

    /**
     * @return {@code written} as code, leading to its {@code @Meta} declaration when resolved, else to the tag at
     *         {@code declarationOffset} when its {@code TagType} is known, else unlinked code
     */
    HtmlChunk tagChunk(@NotNull String written, int declarationOffset) {
        HtmlChunk styled = code(ExtendedGherkinSyntaxHighlighter.TAG, written);
        if (declarationOffset < 0 || written.length() <= 1) {
            return styled;
        }
        if (FeatureDocLinks.resolve(file, declarationOffset + 1) != null) {
            return link(FeatureDocLinks.reference(declarationOffset + 1), styled);
        }
        if (language().tagType(written).isPresent()) {
            return link(FeatureDocLinks.element(declarationOffset), styled);
        }
        return styled;
    }

    /**
     * @return a step as code, colored as the editor colors it: its keyword, the values its definition reads, and its
     *         {@code <column>}s
     */
    HtmlChunk stepCode(@NotNull SyntaxNode step) {
        SyntaxToken keyword = step.keyword();
        SyntaxToken text = step.token(TokenKind.STEP_TEXT);
        List<HtmlChunk> parts = new ArrayList<>();
        if (keyword != null) {
            parts.add(code(ExtendedGherkinSyntaxHighlighter.KEYWORD, keyword.text().strip()));
            parts.add(text(" "));
        }
        if (text == null) {
            return FeatureDocBuilder.row(parts.toArray(HtmlChunk[]::new));
        }
        // the colored parts of the text, by offset: values, then the <column>s, which win over a value they are in
        TreeMap<Integer, Colored> colored = new TreeMap<>();
        language().matchedStepAt(tree(), step.offset()).ifPresent(match -> {
            for (StepMatcher.Argument argument : match.arguments()) {
                StepMatcher.Span span = argument.text();
                if (span != null && span.end() > span.offset()) {
                    colored.put(span.offset(), new Colored(span.end(), ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT));
                }
            }
        });
        for (OutlineParameter parameter : language().parameters(tree())) {
            if (parameter.offset() >= text.offset() && parameter.end() <= text.end()) {
                var before = colored.floorEntry(parameter.offset());
                if (before != null && before.getValue().end() > parameter.offset()) {
                    colored.remove(before.getKey());
                    if (before.getKey() < parameter.offset()) {
                        colored.put(before.getKey(), new Colored(parameter.offset(), before.getValue().key()));
                    }
                    if (before.getValue().end() > parameter.end()) {
                        colored.put(parameter.end(), new Colored(before.getValue().end(), before.getValue().key()));
                    }
                }
                var overlapping = colored.subMap(parameter.offset(), true, parameter.end(), false);
                var last = overlapping.isEmpty() ? null : overlapping.lastEntry();
                Colored tail = last != null && last.getValue().end() > parameter.end() ? last.getValue() : null;
                overlapping.clear();
                if (tail != null) {
                    colored.put(parameter.end(), new Colored(tail.end(), tail.key()));
                }
                colored.put(parameter.offset(),
                        new Colored(parameter.end(), ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER));
            }
        }
        String source = tree().text();
        int at = text.offset();
        for (var entry : colored.entrySet()) {
            int start = entry.getKey();
            if (start < at) {
                continue;
            }
            parts.add(text(source.substring(at, start)));
            parts.add(code(entry.getValue().key(), source.substring(start, entry.getValue().end())));
            at = entry.getValue().end();
        }
        parts.add(text(source.substring(at, text.end()).stripTrailing()));
        return FeatureDocBuilder.row(parts.toArray(HtmlChunk[]::new));
    }

    private record Colored(int end, TextAttributesKey key) {}

    // ---- location ----

    /**
     * @param offset where the documented element is
     * @param self   the container documented, left out of its own location; {@code null} for none
     * @return the location line: the containers {@code offset} is in, each leading to its documentation, then the file
     */
    HtmlChunk location(int offset, @Nullable SyntaxNode self) {
        List<HtmlChunk> path = new ArrayList<>();
        NodeKind innermost = NodeKind.FEATURE;
        for (SyntaxNode node : containers(offset)) {
            if (node != self && node.kind() != NodeKind.BACKGROUND && node.kind() != NodeKind.EXAMPLES) {
                path.add(headerLink(node));
                innermost = node.kind();
            }
        }
        List<HtmlChunk> line = new ArrayList<>();
        line.add(HtmlChunk.icon(ExtendedGherkinIcons.documentationId(innermost), ExtendedGherkinIcons.of(innermost)));
        line.add(HtmlChunk.nbsp());
        if (!path.isEmpty()) {
            line.add(FeatureDocBuilder.joined(" › ", path));
            line.add(text(" "));
        }
        line.add(grayed(file.getName()));
        return FeatureDocBuilder.row(line.toArray(HtmlChunk[]::new));
    }

    /** @return the plain-text location, for one-line hints: such as {@code Feature: Cart › Rule: Refunds} */
    String locationText(int offset, @Nullable SyntaxNode self) {
        List<String> path = new ArrayList<>();
        for (SyntaxNode node : containers(offset)) {
            if (node != self && node.kind() != NodeKind.BACKGROUND && node.kind() != NodeKind.EXAMPLES) {
                path.add(header(node));
            }
        }
        return path.isEmpty() ? file.getName() : String.join(" › ", path);
    }

    private int lineEnd(int offset) {
        String text = tree().text();
        int newline = text.indexOf('\n', offset);
        return newline < 0 ? text.length() : newline;
    }
}
