package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxElement;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.gherkin.tag.TagSyntax;
import io.github.pickleflow.gherkin.writer.GherkinWriter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Structural mutations and tag edits on a {@link DocumentState}.
 */
final class DocumentStructure {

    /** Characters an attribute-free tag name cannot hold in Extended Gherkin, where they open attributes. */
    private static final String ANNOTATION_SYNTAX = "()[]{},=\"'#";

    private DocumentStructure() {}

    static DocumentState renameNode(DocumentState state, SyntaxNode target, String newName) {
        if (DocumentState.breaks(newName)) {
            throw new GherkinException("Cannot rename to '" + newName + "': it holds a line break");
        }
        SyntaxTree tree = state.tree();
        SyntaxToken name = target.token(TokenKind.NAME);
        SyntaxToken colon = target.token(TokenKind.COLON);
        SyntaxToken keyword = Objects.requireNonNull(target.keyword(), "header has keyword");
        if (name != null) {
            if (newName.isEmpty()) {
                int from = colon != null ? colon.end() : name.offset();
                return state.apply(TextEdit.delete(from, name.end()));
            }
            if (colon != null && colon.end() == name.offset()) {
                return state.apply(TextEdit.replace(name.offset(), name.end(), " " + newName));
            }
            return state.apply(TextEdit.replace(name.offset(), name.end(), newName));
        }
        if (newName.isEmpty()) {
            return state;
        }
        if (colon != null) {
            int lineEnd = state.lineEndOffset(tree.line(colon.offset()));
            return state.apply(TextEdit.replace(colon.end(), lineEnd, " " + newName));
        }
        return state.apply(TextEdit.insert(keyword.end(), ": " + newName));
    }

    static DocumentState addFeature(DocumentState state, Feature feature) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        String eol = state.eol();
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        GherkinFormatter.Options options = new GherkinFormatter.Options(state.indentUnit(), 100, eol);
        GherkinWriter writer = new GherkinWriter(state.vocabulary().dialects(), state.docStringLanguages(), options);
        String rendered = writer.write(feature);
        if (features.isEmpty()) {
            if (text.isBlank()) {
                return state.apply(TextEdit.replace(0, text.length(), rendered));
            }
            int insertAt = text.length();
            String prefix = state.hasTrailingBlankLine(insertAt) ? ""
                    : state.endsWithBreak(insertAt) ? eol : eol + eol;
            return state.apply(TextEdit.insert(insertAt, prefix + rendered));
        }
        SyntaxNode last = features.get(features.size() - 1);
        if (!tree.extended(last) && needsExtendedHeader(feature) && !startsWithExtendedDirective(rendered)) {
            rendered = "# extended: true" + eol + rendered;
        }
        String lastLang = tree.dialect(last).languageCode();
        if (!feature.language().equalsIgnoreCase(lastLang) && !startsWithLanguageDirective(rendered)) {
            rendered = "# language: " + feature.language() + eol + rendered;
        }
        int insertAt = state.afterLineBreak(tree.line(last.end() - 1));
        String prefix = state.endsWithBreak(insertAt) ? eol : eol + eol;
        return state.apply(TextEdit.insert(insertAt, prefix + rendered));
    }

    static DocumentState addScenarioToNode(DocumentState state, SyntaxNode feature, SyntaxNode parent,
                                             Scenario scenario) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        String eol = state.eol();
        GherkinDialect dialect = tree.dialect(feature);
        boolean willExtend = tree.extended(feature) || scenarioNeedsExtended(scenario);
        Feature shell = Feature.builder()
                .language(dialect.languageCode())
                .extended(willExtend)
                .name("_")
                .addScenario(scenario)
                .build();
        String rendered = renderShellChild(state, shell,
                state.lineIndent(Objects.requireNonNull(parent.keyword()).offset()));

        List<TextEdit> edits = new ArrayList<>();
        if (willExtend && !tree.extended(feature)) {
            edits.add(promoteExtendedEdit(state, feature));
        }

        // In a Feature, top-level scenarios precede rules; insert before the first rule if any exist.
        List<SyntaxNode> rules = parent.kind() == NodeKind.FEATURE ? parent.nodes(NodeKind.RULE) : List.of();
        if (!rules.isEmpty()) {
            SyntaxNode firstRule = rules.get(0);
            int insertAt = tree.lineStart(tree.line(firstRule.offset()));
            String prefix = state.hasBlankLineBefore(insertAt) ? "" : eol;
            String suffix = trailingBreak(rendered, eol);
            edits.add(TextEdit.insert(insertAt, prefix + rendered + suffix));
            return state.apply(edits);
        }

        SyntaxElement anchor = lastContentBeforeRules(parent);
        int insertAt = state.afterLineBreak(tree.line(anchor.end() - 1));
        String prefix = state.endsWithBreak(insertAt) ? eol : eol + eol;
        String suffix = "";
        if (insertAt < text.length() && !state.isBlankLineAt(insertAt) && !rendered.endsWith(eol + eol)) {
            suffix = trailingBreak(rendered, eol);
        }
        edits.add(TextEdit.insert(insertAt, prefix + rendered + suffix));
        return state.apply(edits);
    }

    static DocumentState addRuleToFeature(DocumentState state, SyntaxNode feature, Rule rule) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        String eol = state.eol();
        GherkinDialect dialect = tree.dialect(feature);
        boolean willExtend = tree.extended(feature) || ruleNeedsExtended(rule);
        Feature shell = Feature.builder()
                .language(dialect.languageCode())
                .extended(willExtend)
                .name("_")
                .addRule(rule)
                .build();
        String rendered = renderShellChild(state, shell,
                state.lineIndent(Objects.requireNonNull(feature.keyword()).offset()));

        List<TextEdit> edits = new ArrayList<>();
        if (willExtend && !tree.extended(feature)) {
            edits.add(promoteExtendedEdit(state, feature));
        }

        List<SyntaxNode> rules = feature.nodes(NodeKind.RULE);
        SyntaxElement anchor = !rules.isEmpty() ? rules.get(rules.size() - 1) : lastContentBeforeRules(feature);
        int insertAt = state.afterLineBreak(tree.line(anchor.end() - 1));
        String prefix = state.endsWithBreak(insertAt) ? eol : eol + eol;
        String suffix = "";
        if (insertAt < text.length() && !state.isBlankLineAt(insertAt) && !rendered.endsWith(eol + eol)) {
            suffix = trailingBreak(rendered, eol);
        }
        edits.add(TextEdit.insert(insertAt, prefix + rendered + suffix));
        return state.apply(edits);
    }

    private static String trailingBreak(String rendered, String eol) {
        return rendered.endsWith(eol) ? eol : eol + eol;
    }

    /**
     * Deletes {@code target}'s lines and one blank line around them. The blank line after it goes when it separated
     * {@code target} from a sibling; when {@code target} is the last child of its block, that blank line separates the
     * block from the next one and stays.
     */
    static DocumentState removeElementNode(DocumentState state, SyntaxNode target) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        int startLine = tree.line(target.offset());
        int endLine = tree.line(target.end() - 1);
        int start = tree.lineStart(startLine);
        int end = state.afterLineBreak(endLine);

        if (end < text.length() && state.isBlankLineAt(end) && (start == 0 || state.hasBlankLineBefore(start)
                || (state.endsPreviousLineWithHeader(start) && hasLaterSibling(tree.root(), target)))) {
            end = state.afterLineBreak(tree.line(end));
        } else if (state.hasBlankLineBefore(start) && (end == text.length() || state.isBlankLineAt(end))) {
            int prevLine = tree.line(start) - 1;
            if (prevLine >= 1) {
                start = tree.lineStart(prevLine);
            }
        }
        return state.apply(TextEdit.delete(start, end));
    }

    /** Whether a node follows {@code target} in the block holding it; nodes know no parent, so it is looked for. */
    private static boolean hasLaterSibling(SyntaxNode node, SyntaxNode target) {
        List<SyntaxNode> children = node.nodes();
        for (int i = 0; i < children.size(); i++) {
            SyntaxNode child = children.get(i);
            if (child == target) {
                return i < children.size() - 1;
            }
            if (child.offset() <= target.offset() && target.end() <= child.end() && hasLaterSibling(child, target)) {
                return true;
            }
        }
        return false;
    }

    static DocumentState addTagToElement(DocumentState state, SyntaxNode feature, SyntaxNode target, Tag tag) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        String eol = state.eol();
        boolean willExtend = tree.extended(feature) || tag.isAnnotation();
        validateTagForWrite(tag, willExtend);

        List<TextEdit> edits = new ArrayList<>();
        TextEdit promoteEdit = (tag.isAnnotation() && !tree.extended(feature))
                ? promoteExtendedEdit(state, feature)
                : null;
        SyntaxToken keyword = Objects.requireNonNull(target.keyword(), "element has keyword");
        String indent = state.lineIndent(keyword.offset());
        SyntaxNode tagsBlock = target.node(NodeKind.TAGS);
        if (tagsBlock == null) {
            int insertAt = tree.lineStart(tree.line(keyword.offset()));
            if (insertAt == 0 && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
                insertAt = 1;
            }
            if (promoteEdit != null && promoteEdit.offset() == promoteEdit.end() && promoteEdit.offset() == insertAt) {
                edits.add(TextEdit.insert(insertAt, promoteEdit.replacement() + formatTagLine(tag, indent, eol) + eol));
            } else {
                if (promoteEdit != null) {
                    edits.add(promoteEdit);
                }
                edits.add(TextEdit.insert(insertAt, formatTagLine(tag, indent, eol) + eol));
            }
            return state.apply(edits);
        }
        if (promoteEdit != null) {
            edits.add(promoteEdit);
        }
        List<SyntaxNode> tagNodes = tagsBlock.nodes(NodeKind.TAG);
        SyntaxNode lastTag = tagNodes.isEmpty() ? null : tagNodes.get(tagNodes.size() - 1);
        if (!tag.isAnnotation() && lastTag != null && lastTag.node(NodeKind.ARGUMENTS) == null) {
            int lastLine = tree.line(lastTag.end() - 1);
            int lineEnd = state.lineEndOffset(lastLine);
            if (text.substring(lastTag.end(), lineEnd).isBlank()) {
                edits.add(TextEdit.insert(lastTag.end(), " " + tag.name()));
                return state.apply(edits);
            }
        }
        int insertAt = state.afterLineBreak(tree.line(tagsBlock.end() - 1));
        edits.add(TextEdit.insert(insertAt, formatTagLine(tag, indent, eol) + eol));
        return state.apply(edits);
    }

    static DocumentState putTagOnElement(DocumentState state, SyntaxNode feature, SyntaxNode target, Tag tag) {
        SyntaxTree tree = state.tree();
        String eol = state.eol();
        boolean willExtend = tree.extended(feature) || tag.isAnnotation();
        validateTagForWrite(tag, willExtend);

        List<SyntaxNode> matches = matchingTags(state, target, tag.name());
        if (matches.isEmpty()) {
            return addTagToElement(state, feature, target, tag);
        }
        List<TextEdit> edits = new ArrayList<>();
        if (tag.isAnnotation() && !tree.extended(feature)) {
            edits.add(promoteExtendedEdit(state, feature));
        }
        SyntaxNode first = matches.get(0);
        String indent = state.lineIndent(first.offset());
        boolean aloneOnLine = isAloneOnLine(state, first);
        if (!tag.isAnnotation()) {
            edits.add(TextEdit.replace(first.offset(), first.end(), tag.name()));
            if (matches.size() > 1) {
                addTagRemovals(state, matches.subList(1, matches.size()), edits);
            }
            return state.apply(edits);
        }
        if (aloneOnLine) {
            edits.add(TextEdit.replace(first.offset(), first.end(), formatTagInline(tag, indent, eol)));
            if (matches.size() > 1) {
                addTagRemovals(state, matches.subList(1, matches.size()), edits);
            }
            return state.apply(edits);
        }
        // Replace an inline plain tag with a multi-attribute/annotation tag on its own new line
        addTagRemovals(state, matches, edits);
        SyntaxNode tagsBlock = Objects.requireNonNull(target.node(NodeKind.TAGS), "tags block");
        int insertAt = state.afterLineBreak(tree.line(tagsBlock.end() - 1));
        edits.add(TextEdit.insert(insertAt, formatTagLine(tag, indent, eol) + eol));
        return state.apply(edits);
    }

    static DocumentState removeTagFromElement(DocumentState state, SyntaxNode target, String name) {
        List<SyntaxNode> matches = matchingTags(state, target, name);
        if (matches.isEmpty()) {
            return state;
        }
        List<TextEdit> edits = new ArrayList<>();
        addTagRemovals(state, matches, edits);
        return state.apply(edits);
    }

    private static List<SyntaxNode> matchingTags(DocumentState state, SyntaxNode target, String name) {
        List<SyntaxNode> matches = new ArrayList<>();
        for (SyntaxNode block : target.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                SyntaxToken tok = tagNode.token(TokenKind.TAG);
                if (tok != null && state.sameTagName(tok.text(), name)) {
                    matches.add(tagNode);
                }
            }
        }
        return matches;
    }

    private static void addTagRemovals(DocumentState state, List<SyntaxNode> removedTags, List<TextEdit> edits) {
        // Group consecutive removals by line so deleting multiple tags on one line never produces overlapping edits.
        SyntaxTree tree = state.tree();
        TreeMap<Integer, List<SyntaxNode>> byLine = new TreeMap<>();
        List<SyntaxNode> multiLine = new ArrayList<>();
        for (SyntaxNode tagNode : removedTags) {
            int startLine = tree.line(tagNode.offset());
            int endLine = tree.line(tagNode.end() - 1);
            if (startLine != endLine) {
                multiLine.add(tagNode);
            } else {
                byLine.computeIfAbsent(startLine, ignored -> new ArrayList<>()).add(tagNode);
            }
        }
        for (SyntaxNode tagNode : multiLine) {
            int startLine = tree.line(tagNode.offset());
            int endLine = tree.line(tagNode.end() - 1);
            boolean beforeClear = isOnlyNonWhitespaceBefore(state, startLine, tagNode.offset());
            if (beforeClear && isOnlyNonWhitespaceAfter(state, endLine, tagNode.end())) {
                edits.add(TextEdit.delete(tree.lineStart(startLine), state.afterLineBreak(endLine)));
            } else if (!beforeClear) {
                int prevNonSpace = lastNonSpaceBefore(state, startLine, tagNode.offset());
                edits.add(TextEdit.delete(prevNonSpace + 1, tagNode.end()));
            } else {
                int start = byLine.containsKey(endLine) ? tree.lineStart(startLine) : tagNode.offset();
                int nextNonSpace = firstNonSpaceAfter(state, endLine, tagNode.end());
                edits.add(TextEdit.delete(start, nextNonSpace));
            }
        }
        for (var entry : byLine.entrySet()) {
            int line = entry.getKey();
            List<SyntaxNode> tagsOnLine = entry.getValue();
            int firstStart = tagsOnLine.get(0).offset();
            int lastEnd = tagsOnLine.get(tagsOnLine.size() - 1).end();
            boolean precededByRemovedMultiLine = multiLineEndsOn(tree, multiLine, line, firstStart);
            boolean nothingBefore = isOnlyNonWhitespaceBefore(state, line, firstStart);
            boolean nothingAfter = isOnlyNonWhitespaceAfter(state, line, lastEnd);
            if (!precededByRemovedMultiLine && nothingBefore && nothingAfter
                    && coversAllTagsBetween(state, line, firstStart, lastEnd, tagsOnLine)) {
                edits.add(TextEdit.delete(tree.lineStart(line), state.afterLineBreak(line)));
                continue;
            }
            for (int i = 0; i < tagsOnLine.size(); i++) {
                SyntaxNode tagNode = tagsOnLine.get(i);
                boolean afterMultiLine = multiLineEndsOn(tree, multiLine, line, tagNode.offset());
                boolean hasPrevContent = !afterMultiLine
                        && !isOnlyNonWhitespaceBefore(state, line, tagNode.offset())
                        && prevContentSurvives(state, line, tagNode.offset(), tagsOnLine, i, multiLine);
                if (hasPrevContent) {
                    int prevNonSpace = lastNonSpaceBefore(state, line, tagNode.offset());
                    edits.add(TextEdit.delete(prevNonSpace + 1, tagNode.end()));
                } else if (!isOnlyNonWhitespaceAfter(state, line, tagNode.end())) {
                    int nextNonSpace = firstNonSpaceAfter(state, line, tagNode.end());
                    edits.add(TextEdit.delete(tagNode.offset(), nextNonSpace));
                } else {
                    int start = afterMultiLine ? tagNode.offset() : tree.lineStart(line);
                    edits.add(TextEdit.delete(start, state.afterLineBreak(line)));
                }
            }
        }
    }

    private static boolean coversAllTagsBetween(DocumentState state, int line, int start, int end,
                                                 List<SyntaxNode> removed) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        int lineStart = tree.lineStart(line);
        int cursor = Math.max(lineStart, start);
        for (SyntaxNode tagNode : removed) {
            if (!text.substring(cursor, tagNode.offset()).isBlank()) {
                return false;
            }
            cursor = tagNode.end();
        }
        return cursor <= end && text.substring(cursor, end).isBlank();
    }

    private static boolean multiLineEndsOn(SyntaxTree tree, List<SyntaxNode> multiLine, int line, int beforeOffset) {
        for (SyntaxNode tagNode : multiLine) {
            if (tree.line(tagNode.end() - 1) == line && tagNode.end() <= beforeOffset) {
                return true;
            }
        }
        return false;
    }

    private static boolean prevContentSurvives(DocumentState state, int line, int beforeOffset,
                                               List<SyntaxNode> removed, int currentIndex,
                                               List<SyntaxNode> multiLine) {
        SyntaxTree tree = state.tree();
        int lineStart = tree.lineStart(line);
        int prevNonSpace = lastNonSpaceBefore(state, line, beforeOffset);
        for (SyntaxNode earlier : multiLine) {
            if (prevNonSpace >= earlier.offset() && prevNonSpace < earlier.end()) {
                return false;
            }
        }
        for (int i = 0; i < currentIndex; i++) {
            SyntaxNode earlier = removed.get(i);
            if (prevNonSpace >= earlier.offset() && prevNonSpace < earlier.end()) {
                return !isOnlyNonWhitespaceBefore(state, line, earlier.offset())
                        && prevContentSurvives(state, line, earlier.offset(), removed, i, multiLine);
            }
        }
        return prevNonSpace >= lineStart;
    }

    private static boolean isAloneOnLine(DocumentState state, SyntaxNode tagNode) {
        SyntaxTree tree = state.tree();
        int startLine = tree.line(tagNode.offset());
        int endLine = tree.line(tagNode.end() - 1);
        return isOnlyNonWhitespaceBefore(state, startLine, tagNode.offset())
                && isOnlyNonWhitespaceAfter(state, endLine, tagNode.end());
    }

    private static boolean isOnlyNonWhitespaceBefore(DocumentState state, int line, int offset) {
        String text = state.text();
        int at = state.tree().lineStart(line);
        while (at < offset) {
            if (!Character.isWhitespace(text.charAt(at))) {
                return false;
            }
            at++;
        }
        return true;
    }

    private static boolean isOnlyNonWhitespaceAfter(DocumentState state, int line, int offset) {
        String text = state.text();
        int end = state.lineEndOffset(line);
        int at = offset;
        while (at < end) {
            if (!Character.isWhitespace(text.charAt(at))) {
                return false;
            }
            at++;
        }
        return true;
    }

    private static int lastNonSpaceBefore(DocumentState state, int line, int offset) {
        String text = state.text();
        int start = state.tree().lineStart(line);
        int at = offset - 1;
        while (at >= start && Character.isWhitespace(text.charAt(at))) {
            at--;
        }
        return at;
    }

    private static int firstNonSpaceAfter(DocumentState state, int line, int offset) {
        String text = state.text();
        int end = state.lineEndOffset(line);
        int at = offset;
        while (at < end && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static String renderShellChild(DocumentState state, Feature shell, String parentIndent) {
        String eol = state.eol();
        GherkinFormatter.Options options = new GherkinFormatter.Options(state.indentUnit(), 100, eol);
        String written = new GherkinWriter(state.vocabulary().dialects(), state.docStringLanguages(), options)
                .write(shell);
        // Strip leading directives + "Feature: _" line + blank separator line
        int marker = written.indexOf(eol + eol);
        if (marker < 0) {
            throw new IllegalStateException("Unexpected shell writer output");
        }
        String childText = written.substring(marker + 2 * eol.length());
        if (parentIndent.isEmpty()) {
            return childText;
        }
        StringBuilder indented = new StringBuilder(childText.length() + 32);
        int pos = 0;
        int len = childText.length();
        while (pos < len) {
            int lineEnd = DocumentState.nextLineBreak(childText, pos);
            String line = childText.substring(pos, lineEnd);
            if (!line.isBlank()) {
                indented.append(parentIndent).append(line);
            }
            if (lineEnd < len) {
                indented.append(eol);
                pos = DocumentState.advanceLineBreak(childText, lineEnd);
            } else {
                break;
            }
        }
        return indented.toString();
    }

    private static SyntaxElement lastContentBeforeRules(SyntaxNode parent) {
        SyntaxNode found = null;
        for (SyntaxElement child : parent.children()) {
            if (child instanceof SyntaxNode inner && inner.kind() != NodeKind.RULE && inner.kind() != NodeKind.TAGS) {
                found = inner;
            }
        }
        if (found != null) {
            return found;
        }
        return Objects.requireNonNull(parent.keyword(), "parent has keyword");
    }

    private static TextEdit promoteExtendedEdit(DocumentState state, SyntaxNode feature) {
        SyntaxTree tree = state.tree();
        String text = state.text();
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        int featureIndex = features.indexOf(feature);
        int searchFrom = featureIndex > 0 ? features.get(featureIndex - 1).end() : 0;
        SyntaxToken lastExtended = findLastExtendedDirective(tree, searchFrom, feature.offset());
        if (lastExtended != null) {
            return TextEdit.replace(lastExtended.offset(), lastExtended.end(), "# extended: true");
        }
        int insertAt = tree.lineStart(tree.line(feature.offset()));
        if (insertAt == 0 && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
            insertAt = 1;
        }
        return TextEdit.insert(insertAt, "# extended: true" + state.eol());
    }

    private static @Nullable SyntaxToken findLastExtendedDirective(SyntaxTree tree, int from, int to) {
        SyntaxToken found = null;
        for (SyntaxElement child : tree.root().children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE
                    && token.offset() >= from && token.end() <= to && isExtendedDirective(token.text())) {
                found = token;
            }
        }
        return found;
    }

    private static void validateTagForWrite(Tag tag, boolean extended) {
        // a tag name holds no whitespace, line breaks included: Tag refuses it
        if (extended && !tag.isAnnotation()
                && tag.nameWithoutPrefix().chars().anyMatch(c -> ANNOTATION_SYNTAX.indexOf(c) >= 0)) {
            throw new GherkinException("Cannot write the tag " + tag.name() + " in an extended feature: "
                    + "its name would read as attributes");
        }
    }

    private static String formatTagInline(Tag tag, String indent, String eol) {
        if (!tag.isAnnotation()) {
            return tag.name();
        }
        String printed = TagSyntax.printWrapped(tag, indent);
        return eol.equals("\n") ? printed : printed.replace("\n", eol);
    }

    private static String formatTagLine(Tag tag, String indent, String eol) {
        return indent + formatTagInline(tag, indent, eol);
    }

    private static boolean isExtendedDirective(String comment) {
        if (!comment.startsWith("#")) {
            return false;
        }
        int at = 1;
        while (at < comment.length() && Character.isWhitespace(comment.charAt(at))) {
            at++;
        }
        String lower = comment.substring(at).toLowerCase(Locale.ROOT);
        if (!lower.startsWith("extended")) {
            return false;
        }
        at += "extended".length();
        while (at < comment.length() && Character.isWhitespace(comment.charAt(at))) {
            at++;
        }
        return at < comment.length() && comment.charAt(at) == ':';
    }

    private static boolean startsWithExtendedDirective(String rendered) {
        int lineEnd = DocumentState.nextLineBreak(rendered, 0);
        return isExtendedDirective(rendered.substring(0, lineEnd).strip());
    }

    private static boolean startsWithLanguageDirective(String rendered) {
        int pos = 0;
        for (int i = 0; i < 2 && pos < rendered.length(); i++) {
            int lineEnd = DocumentState.nextLineBreak(rendered, pos);
            String line = rendered.substring(pos, lineEnd).strip();
            if (!line.startsWith("#")) {
                return false;
            }
            String rest = line.substring(1).stripLeading();
            if (rest.startsWith("language") && rest.substring("language".length()).stripLeading().startsWith(":")) {
                return true;
            }
            pos = DocumentState.advanceLineBreak(rendered, lineEnd);
        }
        return false;
    }

    private static boolean needsExtendedHeader(Feature feature) {
        if (feature.extended() || annotatedTags(feature.tags())) {
            return true;
        }
        for (Scenario scenario : feature.scenarios()) {
            if (scenarioNeedsExtended(scenario)) {
                return true;
            }
        }
        for (Rule rule : feature.rules()) {
            if (ruleNeedsExtended(rule)) {
                return true;
            }
        }
        return false;
    }

    private static boolean ruleNeedsExtended(Rule rule) {
        if (annotatedTags(rule.tags())) {
            return true;
        }
        for (Scenario scenario : rule.scenarios()) {
            if (scenarioNeedsExtended(scenario)) {
                return true;
            }
        }
        return false;
    }

    private static boolean scenarioNeedsExtended(Scenario scenario) {
        if (annotatedTags(scenario.tags())) {
            return true;
        }
        for (var examples : scenario.examples()) {
            if (annotatedTags(examples.tags())) {
                return true;
            }
        }
        return false;
    }

    private static boolean annotatedTags(List<Tag> tags) {
        for (Tag tag : tags) {
            if (tag.isAnnotation()) {
                return true;
            }
        }
        return false;
    }
}
